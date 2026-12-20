import { writeText } from "@tauri-apps/plugin-clipboard-manager";
import { openUrl } from "@tauri-apps/plugin-opener";
import { SvelteMap, SvelteSet } from "svelte/reactivity";
import { api, type Bookmark, type Folder, type Placement, type PostLink } from "./api";
import { FolderTree } from "./folders";
import { matching, tagsByUse, titleOf } from "./text";

/** 棚で選べる場所。フォルダなら、そのID */
export const ALL = "all";
export const UNSORTED = "unsorted";

interface Notice {
  text: string;
  undo?: () => Promise<void>;
}

/** ポストにURLが複数あり、ほかのものもブックマークできる */
export interface Choice {
  postUrl: string;
  links: PostLink[];
  /** 追加しようとしたら、書き方の違うURLで保存済みだったもの */
  saved: SvelteSet<string>;
}

class Library {
  bookmarks = $state.raw<Bookmark[]>([]);
  folders = $state.raw<Folder[]>([]);
  loaded = $state(false);
  place = $state(ALL);
  query = $state("");
  selected = $state.raw<ReadonlySet<string>>(new Set());
  /** キーボードで動くときの、今いるカード */
  current = $state<string | null>(null);
  notice = $state.raw<Notice | null>(null);
  /** カードのメニューを出す場所 */
  menu = $state.raw<{ x: number; y: number } | null>(null);
  /** ドラッグしている最中のブックマーク */
  dragging = $state.raw<string[]>([]);
  /** ブックマークのIDごとの、ポストの中のURL */
  readonly choices = new SvelteMap<string, Choice>();

  readonly tree = $derived(new FolderTree(this.folders));
  readonly folder = $derived(this.tree.find(this.place));
  readonly placeName = $derived(this.nameOf(this.place));
  readonly shown = $derived(matching(this.#inPlace(this.place), this.query));
  readonly chosen = $derived(this.bookmarks.filter((b) => this.selected.has(b.id)));
  readonly tags = $derived(tagsByUse(this.bookmarks));

  /** Shiftを押しながら選ぶときの起点 */
  #anchor: string | null = null;
  #noticeTimer = 0;

  #inPlace(place: string): Bookmark[] {
    if (place === ALL) return this.bookmarks;
    const folderId = place === UNSORTED ? null : place;
    return this.bookmarks.filter((b) => b.folderId === folderId);
  }

  countIn(place: string): number {
    return this.#inPlace(place).length;
  }

  nameOf(place: string): string {
    if (place === ALL) return "すべて";
    if (place === UNSORTED) return "未整理";
    return this.tree.find(place)?.name ?? "";
  }

  async reload() {
    const { bookmarks, folders } = await api.library();
    this.bookmarks = bookmarks;
    this.folders = folders;
    this.loaded = true;
    // 見ていたフォルダが、ほかの端末で消えた
    if (this.place !== ALL && this.place !== UNSORTED && !this.folder) this.goTo(ALL);
  }

  /** 変更を保存して、画面を読み直す。失敗したら知らせる */
  async change<T>(work: () => Promise<T>): Promise<T | undefined> {
    try {
      const result = await work();
      await this.reload();
      return result;
    } catch (e) {
      console.error(e);
      this.notify({ text: `保存できませんでした（${e}）` });
    }
  }

  notify(notice: Notice | null) {
    clearTimeout(this.#noticeTimer);
    this.notice = notice;
    if (notice) this.#noticeTimer = window.setTimeout(() => (this.notice = null), 7000);
  }

  async undo() {
    const undo = this.notice?.undo;
    this.notify(null);
    if (undo) await this.change(undo);
  }

  goTo(place: string) {
    this.place = place;
    this.query = "";
    this.clearSelection();
  }

  search(query: string) {
    this.query = query;
    this.clearSelection();
  }

  clearSelection() {
    this.selected = new Set();
    this.#anchor = null;
  }

  selectOnly(id: string) {
    this.selected = new Set([id]);
    this.#anchor = this.current = id;
  }

  selectAll() {
    this.selected = new Set(this.shown.map((b) => b.id));
  }

  /** Ctrlなら1つずつ足し引きし、Shiftなら起点からそこまでを選ぶ */
  click(id: string, keys: { ctrlKey: boolean; shiftKey: boolean }) {
    this.current = id;
    const ids = this.shown.map((b) => b.id);
    const from = this.#anchor === null ? -1 : ids.indexOf(this.#anchor);
    if (keys.shiftKey && from >= 0) {
      const to = ids.indexOf(id);
      const range = ids.slice(Math.min(from, to), Math.max(from, to) + 1);
      this.selected = new Set(keys.ctrlKey ? [...this.selected, ...range] : range);
    } else if (keys.ctrlKey) {
      const next = new Set(this.selected);
      if (!next.delete(id)) next.add(id);
      this.selected = next;
      this.#anchor = id;
    } else {
      this.selectOnly(id);
    }
  }

  async open(url: string) {
    try {
      await openUrl(url);
    } catch (e) {
      console.error(e);
      this.notify({ text: "ページを開けませんでした" });
    }
  }

  async copyUrls(bookmarks: Bookmark[]) {
    try {
      await writeText(bookmarks.map((b) => b.url).join("\n"));
      this.notify({ text: "URLをコピーしました" });
    } catch (e) {
      console.error(e);
      this.notify({ text: "URLをコピーできませんでした" });
    }
  }

  async move(ids: readonly string[], folderId: string | null) {
    const moving = this.bookmarks.filter((b) => ids.includes(b.id) && b.folderId !== folderId);
    if (moving.length === 0) return;
    const back: Placement[] = moving.map(({ id, folderId }) => ({ id, folderId }));
    await this.change(() => api.place(back.map(({ id }) => ({ id, folderId }))));
    if (ids.length > 1) this.clearSelection();
    const what = moving.length > 1 ? `${moving.length}件を` : "";
    this.notify({ text: `${what}${this.nameOf(folderId ?? UNSORTED)}に移しました`, undo: () => api.place(back) });
  }

  async remove(ids: string[]) {
    const first = this.bookmarks.find((b) => b.id === ids[0]);
    if (!first) return;
    await this.change(() => api.setDeleted(ids, true));
    this.clearSelection();
    const what = ids.length > 1 ? `${ids.length}件` : `「${titleOf(first).slice(0, 24)}」`;
    this.notify({ text: `${what}を削除しました`, undo: () => api.setDeleted(ids, false) });
  }

  /** @returns URLとして読み取れたか */
  async add(text: string, folderId: string | null): Promise<boolean> {
    const added = await this.change(() => api.add(text, folderId));
    if (added === null) return false;
    if (added) {
      // すでに別の場所に保存してあっても、見えるところへ移ってから選ぶ
      if (!this.shown.some((b) => b.id === added.id)) this.goTo(ALL);
      this.selectOnly(added.id);
      if (added.alreadySaved) this.notify({ text: "保存済みです" });
    }
    return true;
  }

  /** ドラッグや貼り付けで届いたURLを追加する。見ている場所は変えない */
  async addUrls(urls: string[], folderId: string | null) {
    const added = await this.change(async () => {
      const results = [];
      for (const url of urls) results.push(await api.add(url, folderId));
      return results.filter((r) => r !== null);
    });
    if (!added) return;
    const fresh = added.filter((a) => !a.alreadySaved).length;
    const visible = added.filter((a) => this.shown.some((b) => b.id === a.id));
    if (visible[0]) {
      this.selectOnly(visible[0].id);
      if (visible.length > 1) this.selected = new Set(visible.map((a) => a.id));
    }
    const count = fresh > 1 ? `${fresh}件を` : "";
    if (fresh > 0) this.notify({ text: `${count}${this.nameOf(folderId ?? UNSORTED)}に追加しました` });
    else if (added.length > 0) this.notify({ text: "保存済みです" });
  }

  offer({ id, postUrl, links }: { id: string; postUrl: string; links: PostLink[] }) {
    this.choices.set(id, { postUrl, links, saved: new SvelteSet() });
  }

  async addLink(choice: Choice, link: PostLink, folderId: string | null) {
    const added = await this.change(() => api.addLink(choice.postUrl, link, folderId));
    if (!added) return;
    if (added.alreadySaved) choice.saved.add(link.url);
    this.notify({ text: added.alreadySaved ? "保存済みです" : `${this.nameOf(folderId ?? UNSORTED)}に追加しました` });
  }

  /** 追加したポストの中のURLが、すでに保存してあった */
  async merged({ from, to }: { from: string; to: string }) {
    if (!this.selected.has(from)) return;
    await this.reload();
    if (!this.shown.some((b) => b.id === to)) this.goTo(ALL);
    this.selectOnly(to);
    this.notify({ text: "保存済みです。ポストの内容をメモに足しました" });
  }

  async deleteFolder(folder: Folder) {
    if (this.place === folder.id) this.goTo(folder.parentId ?? UNSORTED);
    await this.change(() => api.deleteFolder(folder.id));
  }
}

export const library = new Library();

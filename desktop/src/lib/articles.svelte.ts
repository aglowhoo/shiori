import { SvelteSet } from "svelte/reactivity";
import { api, type Bookmark } from "./api";
import { extractArticle } from "./extract";
import { library } from "./library.svelte";

type Result = "saved" | "unreadable" | "offline" | "gone" | "failed";

const FAILURES: Record<Exclude<Result, "saved">, string> = {
  unreadable: "本文を取り出せないページでした",
  offline: "ページにつながりませんでした。インターネットの接続を確かめて、もう一度お試しください",
  gone: "保存している間にブックマークが変わったため、本文は保存しませんでした",
  failed: "本文を保存できませんでした",
};

/** 同時に保存する数 */
const WORKERS = 3;

/** Xのポストの本文は、メモに入っている */
export const canSave = (bookmark: Bookmark) => !bookmark.isPost;

class Articles {
  /** 本文を保存している最中のブックマーク */
  readonly saving = new SvelteSet<string>();
  /** 読む画面に出しているブックマーク */
  reading = $state<string | null>(null);

  /** @returns うまくいかなかったときの説明。保存できたら null */
  async save(bookmark: Bookmark): Promise<string | null> {
    const result = await this.#save(bookmark);
    await library.reload().catch(console.error);
    return result === "saved" ? null : FAILURES[result];
  }

  async saveAll(bookmarks: Bookmark[]) {
    const targets = bookmarks.filter(canSave);
    if (targets.length === 0) return library.notify({ text: "Xのポストの本文は、メモに入っています" });
    const waiting = [...targets];
    const results: Result[] = [];
    const work = async () => {
      for (let next = waiting.shift(); next; next = waiting.shift()) {
        results.push(await this.#save(next));
        await library.reload().catch(console.error);
      }
    };
    await Promise.all(Array.from({ length: WORKERS }, work));
    const saved = results.filter((r) => r === "saved").length;
    const failure = results.find((r) => r === "offline") ?? results.find((r) => r !== "saved");
    if (!failure) library.notify({ text: `${saved}件の本文を保存しました` });
    else if (saved > 0) library.notify({ text: `${targets.length}件のうち${saved}件の本文を保存しました` });
    else library.notify({ text: FAILURES[failure as keyof typeof FAILURES] });
  }

  async #save({ id, url }: Bookmark): Promise<Result> {
    if (this.saving.has(id)) return "saved";
    this.saving.add(id);
    try {
      const page = await api.loadPage(url);
      if (page.status !== "found") return page.status;
      let body = extractArticle(page.html, page.url);
      if (!body) {
        const rendered = await api.renderPage(page.url);
        body = rendered ? extractArticle(rendered, page.url) : null;
      }
      if (!body) return "unreadable";
      await this.#savePictures(id, body, page.url);
      return (await api.saveArticle(id, url, body.innerHTML)) ? "saved" : "gone";
    } catch (e) {
      console.error(e);
      return "failed";
    } finally {
      this.saving.delete(id);
    }
  }

  /** 画像を保存し、読む画面で場所を空けて待てるよう、大きさをHTMLに書く */
  async #savePictures(id: string, body: HTMLElement, referer: string) {
    const pictures = Map.groupBy(body.querySelectorAll("img"), (img) => img.getAttribute("src")!);
    const sizes = await api.loadPictures(id, [...pictures.keys()], referer);
    [...pictures.values()].forEach((images, i) => {
      const size = sizes[i];
      for (const img of size ? images : []) {
        img.setAttribute("width", String(size![0]));
        img.setAttribute("height", String(size![1]));
      }
    });
  }

  async remove(id: string) {
    await library.change(() => api.deleteArticle(id));
    library.notify({ text: "保存した本文を消しました" });
  }
}

export const articles = new Articles();

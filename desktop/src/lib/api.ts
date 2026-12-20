import { invoke } from "@tauri-apps/api/core";

export interface Bookmark {
  id: string;
  url: string;
  title: string;
  description: string;
  siteName: string;
  imageUrl: string | null;
  /** 画像の横÷縦。まだ読み込んでいなければ null */
  imageRatio: number | null;
  iconUrl: string | null;
  /** 0xAARRGGBB。符号つきなので負の数になる */
  siteColor: number | null;
  memo: string;
  sourceUrl: string | null;
  folderId: string | null;
  tags: string[];
  createdAt: number;
  /** ページの情報をまだ取れていない */
  isLoading: boolean;
  hasArticle: boolean;
  /** Xのポストそのもの */
  isPost: boolean;
}

export interface Folder {
  id: string;
  name: string;
  colorIndex: number;
  parentId: string | null;
}

export interface Placement {
  id: string;
  folderId: string | null;
}

export interface Added {
  id: string;
  alreadySaved: boolean;
}

/** ポストの中のURL。`note` は、これをブックマークしたときのメモ */
export interface PostLink {
  url: string;
  note: string;
}

type ArticlePage = { status: "found"; html: string; url: string } | { status: "unreadable" | "offline" };

/** 保存した本文。`position` と `offset` は、前に読んでいたところ */
interface SavedArticle {
  html: string;
  savedAt: number;
  position: number;
  offset: number;
}

export interface SyncState {
  /** ログインしているGoogleアカウント */
  account: string | null;
  lastSync: number | null;
  status: "idle" | "running" | "signingIn" | "failed";
  problem: "offline" | "signInExpired" | "newerApp" | "other" | null;
  /** 原因を調べるための文 */
  detail: string | null;
}

export const api = {
  library: () => invoke<{ bookmarks: Bookmark[]; folders: Folder[] }>("library"),
  /** URLとして読み取れなければ null */
  add: (text: string, folderId: string | null) =>
    invoke<Added | null>("add", { text, folderId }),
  addLink: (postUrl: string, link: PostLink, folderId: string | null) =>
    invoke<Added>("add_link", { postUrl, ...link, folderId }),
  refreshMeta: (id: string) => invoke<void>("refresh_meta", { id }),
  loadPage: (url: string) => invoke<ArticlePage>("load_page", { url }),
  /** スクリプトで中身を組み立てるページを、組み立て終わったHTMLにする */
  renderPage: (url: string) => invoke<string | null>("render_page", { url }),
  /** 本文の画像を読んでおく。読めたものの幅と高さを、同じ順に返す */
  loadPictures: (id: string, urls: string[], referer: string) =>
    invoke<([number, number] | null)[]>("load_pictures", { id, urls, referer }),
  /** @returns 保存できたか。待っている間に消したり、別のページに変わったりしていたら false */
  saveArticle: (id: string, url: string, html: string) => invoke<boolean>("save_article", { id, url, html }),
  article: (id: string) => invoke<SavedArticle | null>("article", { id }),
  setImageRatio: (id: string, imageUrl: string, ratio: number) =>
    invoke<void>("set_image_ratio", { id, imageUrl, ratio }),
  setPosition: (id: string, position: number, offset: number) =>
    invoke<void>("set_position", { id, position, offset }),
  deleteArticle: (id: string) => invoke<void>("delete_article", { id }),
  setTitle: (id: string, title: string) => invoke<void>("set_title", { id, title }),
  editMemo: (id: string, before: string, after: string) => invoke<void>("edit_memo", { id, before, after }),
  addTag: (id: string, tag: string) => invoke<void>("add_tag", { id, tag }),
  removeTag: (id: string, tag: string) => invoke<void>("remove_tag", { id, tag }),
  place: (placements: Placement[]) => invoke<void>("place", { placements }),
  setDeleted: (ids: string[], deleted: boolean) => invoke<void>("set_deleted", { ids, deleted }),
  createFolder: (name: string, colorIndex: number, parentId: string | null) =>
    invoke<string>("create_folder", { name, colorIndex, parentId }),
  updateFolder: (id: string, name: string, colorIndex: number, parentId: string | null) =>
    invoke<void>("update_folder", { id, name, colorIndex, parentId }),
  deleteFolder: (id: string) => invoke<void>("delete_folder", { id }),
  syncState: () => invoke<SyncState>("sync_state"),
  syncNow: () => invoke<void>("sync_now"),
  signIn: () => invoke<void>("sign_in"),
  cancelSignIn: () => invoke<void>("cancel_sign_in"),
  /** このパソコンのブックマークは残す */
  signOut: () => invoke<void>("sign_out"),
};

import type { Bookmark } from "./api";

export function hostOf(url: string): string {
  const host = url.replace(/^.*?:\/\//, "").split(/[/?#]/)[0] ?? "";
  return host.replace(/^[^@]*@/, "").replace(/^www\./, "").toLowerCase();
}

export const siteOf = (b: Bookmark) => b.siteName.trim() || hostOf(b.url);

/** 題名がまだないときに、代わりに見せるURL */
export const shortUrl = (url: string) => url.replace(/^.*?:\/\//, "").replace(/^www\./, "").replace(/\/+$/, "");

export const titleOf = (b: Bookmark) => b.title.trim() || shortUrl(b.url);

/** メモの中の「名前（@ハンドル）」の行。この次の行から、空行までがポストの本文 */
const AUTHOR = /^.+（@\w{1,15}）$/;

/**
 * ヘッドラインに出す題名と、その下に添える名前。
 * Xのポストは題名では中身が分からないので、メモに入れた本文を題名にし、書いた人を添える
 */
export function headlineOf(b: Bookmark): { title: string; byline: string } {
  if (b.isPost) {
    const lines = b.memo.split("\n").map((line) => line.trim());
    const at = lines.findIndex((line) => AUTHOR.test(line));
    const rest = at < 0 ? [] : lines.slice(at + 1);
    const end = rest.indexOf("");
    const body = rest.slice(0, end < 0 ? undefined : end).join(" ");
    if (body) return { title: body, byline: lines[at]! };
  }
  return { title: titleOf(b), byline: siteOf(b) };
}

export function timeAgo(millis: number): string {
  const minutes = Math.floor((Date.now() - millis) / 60_000);
  const days = Math.floor(minutes / (60 * 24));
  if (minutes < 1) return "たった今";
  if (minutes < 60) return `${minutes}分前`;
  if (days < 1) return `${Math.floor(minutes / 60)}時間前`;
  if (days < 31) return `${days}日前`;
  if (days < 365) return `${Math.floor(days / 30)}か月前`;
  return `${Math.floor(days / 365)}年前`;
}

/** 大文字/小文字、全角/半角の英数字、カタカナ/ひらがなの違いをなくす */
const fold = (text: string) =>
  text
    .replace(/[！-～]/g, (c) => String.fromCharCode(c.charCodeAt(0) - 0xfee0))
    .replace(/[ァ-ヶ]/g, (c) => String.fromCharCode(c.charCodeAt(0) - 0x60))
    .replaceAll("\u3000", " ")
    .toLowerCase();

/** 空白で区切った語をすべて含むものだけを残す */
export function matching(bookmarks: Bookmark[], query: string): Bookmark[] {
  const words = fold(query)
    .split(" ")
    .map((w) => w.replace(/^#/, ""))
    .filter(Boolean);
  if (words.length === 0) return bookmarks;
  return bookmarks.filter((b) => {
    const text = fold([b.title, b.url, b.memo, b.description, b.siteName, b.tags.join(" ")].join("\n"));
    return words.every((w) => text.includes(w));
  });
}

/** 入力をタグ名に整える。「#」と前後の空白を除く */
export const normalizeTag = (input: string) =>
  input
    .trim()
    .replace(/^[#＃]+/, "")
    .trim()
    .slice(0, 40);

/** 使われている順のタグ */
export function tagsByUse(bookmarks: Bookmark[]): string[] {
  const counts = new Map<string, number>();
  for (const tag of bookmarks.flatMap((b) => b.tags)) counts.set(tag, (counts.get(tag) ?? 0) + 1);
  return [...counts].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).map(([tag]) => tag);
}

// ページから本文だけを取り出す。残す形はスマホ版（ArticleHtml.kt）と同じなので、どちらで保存しても両方で読める。
// DOMParserで作った文書の中では、スクリプトは動かず、画像も読まれない。

import { Readability } from "@mozilla/readability";

/** これより短く画像もなければ、本文とはみなさない（ログインを求めるだけのページなど） */
const MIN_TEXT = 100;
const BREAK = "\uE000";
const KEPT = new Set(["href", "src", "alt", "start", "width", "height"]);

/** @param location ページのURL。見つからなければ null */
export function extractArticle(html: string, location: string): HTMLElement | null {
  const doc = new DOMParser().parseFromString(html, "text/html");
  const base = absolute(doc.querySelector("base[href]")?.getAttribute("href"), location) || location;
  useBase(doc, base);
  prepare(doc, base);
  // 抽出の途中で<br>が消え、改行だけで段落を分けたページが1行につながってしまう。印の文字に替えておき、あとで戻す
  doc.querySelectorAll("br").forEach((br) => br.replaceWith(BREAK));
  const found = new Readability<Node>(doc, { disableJSONLD: true, serializer: (node) => node }).parse();
  const body = found?.content as HTMLElement | null | undefined;
  if (!body) return null;
  restoreBreaks(body);
  for (const img of body.querySelectorAll("img")) {
    const url = absolute(img.getAttribute("src"), base);
    if (url && !/\.svg$/i.test(url.split("?")[0]!)) img.setAttribute("src", url);
    else img.remove();
  }
  for (const link of body.querySelectorAll("a")) {
    const url = absolute(link.getAttribute("href"), base);
    // ページの中への移動は外す
    if (url && !url.startsWith(`${base.split("#")[0]}#`)) link.setAttribute("href", url);
    else unwrap(link);
  }
  for (const element of [body, ...body.querySelectorAll("*")]) {
    for (const name of element.getAttributeNames()) if (!KEPT.has(name)) element.removeAttribute(name);
  }
  // 何も意味しない入れ物を外して、保存する量と開く時間を減らす
  for (const span of body.querySelectorAll("span")) if (!span.hasAttributes()) unwrap(span);
  const length = (body.textContent ?? "").replace(/\s+/g, " ").trim().length;
  return length >= MIN_TEXT || body.querySelector("img") ? body : null;
}

/** http(s)のURLにする。できなければ空文字列 */
function absolute(link: string | null | undefined, base: string): string {
  if (!link || !URL.canParse(link, base)) return "";
  const url = new URL(link, base);
  return url.protocol.startsWith("http") ? url.href : "";
}

/** Readabilityが相対URLを直すときの基準 */
function useBase(doc: Document, base: string) {
  doc.querySelectorAll("base").forEach((old) => old.remove());
  const element = doc.createElement("base");
  element.href = base;
  doc.head.prepend(element);
}

const unwrap = (element: Element) => element.replaceWith(...element.childNodes);

function restoreBreaks(body: HTMLElement) {
  const texts = body.ownerDocument.createTreeWalker(body, NodeFilter.SHOW_TEXT);
  const marked: Node[] = [];
  while (texts.nextNode()) if (texts.currentNode.nodeValue?.includes(BREAK)) marked.push(texts.currentNode);
  for (const node of marked) {
    const lines = node.nodeValue!.split(BREAK);
    const parts = lines.flatMap((line, i) => [...(i > 0 ? [body.ownerDocument.createElement("br")] : []), line]);
    (node as Text).replaceWith(...parts.filter((part) => part !== ""));
  }
}

function prepare(doc: Document, base: string) {
  // 仮の画像だけを置き、本物をnoscriptに入れているページがある
  for (const hidden of doc.querySelectorAll("noscript")) {
    const before = hidden.previousElementSibling;
    const real = hidden.querySelector("img");
    if (real && before?.localName === "img" && !realPicture(before, base)) before.replaceWith(real);
    hidden.remove();
  }
  doc.querySelectorAll("script, style, template, form, button, dialog").forEach((e) => e.remove());
  // 外字や絵文字は文字の代わりなので、説明の文に置き換える
  for (const img of doc.querySelectorAll('img.gaiji, img.emoji, img[class*="emoji"], img[src*="/emoji/"]')) {
    img.replaceWith(img.getAttribute("alt") ?? "");
  }
  for (const img of doc.querySelectorAll("img")) {
    const url = realPicture(img, base);
    if (!url || isTiny(img)) img.remove();
    else img.setAttribute("src", url);
  }
  // はてなのキーワードのような自動リンク
  doc.querySelectorAll("a.keyword, a.okeyword").forEach(unwrap);
  for (const frame of doc.querySelectorAll("iframe")) {
    const url = absolute(frame.getAttribute("src"), base) || absolute(frame.getAttribute("data-src"), base);
    const video = /youtube(?:-nocookie)?\.com\/embed\/([\w-]+)/.exec(url)?.[1];
    if (!video) {
      frame.remove();
      continue;
    }
    const link = doc.createElement("a");
    link.href = `https://www.youtube.com/watch?v=${video}`;
    link.textContent = "YouTubeの動画を開く";
    const line = doc.createElement("p");
    line.append(link);
    frame.replaceWith(line);
  }
}

/** あとから読み込む作りのページでは、src に仮の画像が入っている */
function realPicture(img: Element, base: string): string {
  const named = ["data-src", "data-original", "data-lazy-src", "src"].map((name) => absolute(img.getAttribute(name), base));
  const sets = ["srcset", "data-srcset"].map((name) => largest(img.getAttribute(name) ?? "", base));
  return [...named, ...sets].find(Boolean) ?? "";
}

function largest(srcset: string, base: string): string {
  const options = srcset.split(/,\s+/).map((option) => {
    const [link, size] = option.trim().split(/\s+/);
    return { url: absolute(link, base), size: parseFloat(size ?? "") || 1 };
  });
  return options.filter((o) => o.url).reduce((best, o) => (o.size > best.size ? o : best), { url: "", size: 0 }).url;
}

/** 計測用の点や、文中の小さな印 */
const isTiny = (img: Element) =>
  ["width", "height"].some((name) => {
    const size = /^(\d+)(px)?$/.exec(img.getAttribute(name) ?? "")?.[1];
    return size !== undefined && Number(size) <= 32;
  });

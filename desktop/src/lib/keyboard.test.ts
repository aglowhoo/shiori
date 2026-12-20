import { expect, test } from "vitest";
import type { Bookmark } from "./api";
import { nextCard } from "./keyboard";
import { stack } from "./masonry";
import { headlineOf } from "./text";
import { mayHaveUrls, urlsIn } from "./transfer";

/** 3列に7枚 */
const grid = Array.from({ length: 7 }, (_, i) => ({ left: (i % 3) * 200, top: Math.floor(i / 3) * 210 }));

test("矢印キーでカードを移る", () => {
  expect(nextCard(grid, -1, "ArrowDown")).toBe(0);
  expect(nextCard(grid, 1, "ArrowDown")).toBe(4);
  expect(nextCard(grid, 4, "ArrowUp")).toBe(1);
  expect(nextCard(grid, 2, "ArrowRight")).toBe(3);
  expect(nextCard(grid, 0, "ArrowLeft")).toBe(0);
  // 下の行に同じ列がなければ、いちばん近いカード。行がなければ動かない
  expect(nextCard(grid, 5, "ArrowDown")).toBe(6);
  expect(nextCard(grid, 6, "ArrowDown")).toBe(6);
  expect(nextCard(grid, 1, "ArrowUp")).toBe(1);
  expect(nextCard(grid, 3, "End")).toBe(6);
});

test("段違いに並べて、上下に移る", () => {
  const { places, end } = stack([100, 200, 150, 80, 60], 3);
  expect(places.map((p) => p.column)).toEqual([0, 1, 2, 0, 2]);
  expect(places.map((p) => p.top)).toEqual([0, 0, 0, 110, 160]);
  expect(end).toBe(230);
  const rects = places.map(({ column, top }) => ({ left: column * 200, top }));
  expect(nextCard(rects, 0, "ArrowDown")).toBe(3);
  expect(nextCard(rects, 4, "ArrowUp")).toBe(2);
  expect(nextCard(rects, 3, "ArrowUp")).toBe(0);
});

test("ヘッドラインでは、ポストの本文を題名にする", () => {
  const post = (memo: string, isPost = true) =>
    headlineOf({ url: "https://x.com/a/status/1", title: "Xユーザーのaさん", siteName: "X", memo, isPost } as Bookmark);
  expect(post("あとで読む\n\nだれか（@someone）\n1行目\n2行目\n\n返信先\nほか（@other）\n元の話")).toEqual({
    title: "1行目 2行目",
    byline: "だれか（@someone）",
  });
  expect(post("a（@a）")).toEqual({ title: "Xユーザーのaさん", byline: "X" });
  expect(post("a（@a）\n本文", false).title).toBe("Xユーザーのaさん");
});

test("外から来たURLを読む", () => {
  const data = (values: Record<string, string>) =>
    ({ types: Object.keys(values), getData: (type: string) => values[type] ?? "" }) as unknown as DataTransfer;
  const list = data({ "text/uri-list": "# 題名\r\nhttps://e.com/a\r\nhttps://e.com/b", "text/plain": "https://e.com/c" });
  expect(urlsIn(list)).toEqual(["https://e.com/a", "https://e.com/b"]);
  expect(urlsIn(data({ "text/plain": " https://e.com/a \nhttps://e.com/a" }))).toEqual(["https://e.com/a"]);
  expect(urlsIn(data({ "text/plain": "ただの文 https://e.com/a" }))).toEqual([]);
  expect(mayHaveUrls(list)).toBe(true);
  expect(mayHaveUrls(data({ Files: "" }))).toBe(false);
  expect(mayHaveUrls(data({ "text/x-shiori": "", "text/plain": "" }))).toBe(false);
});

// 例はスマホ版（ArticleTest.kt）と同じ
import { expect, test } from "vitest";
import { parseArticle, textOf, type Block, type Run } from "./blocks";
import { extractArticle } from "./extract";

const texts = (html: string) => parseArticle(html).flatMap((b) => (b.kind === "words" ? [textOf(b.runs)] : []));
const words = (text: string, more: object = {}): Block => ({
  kind: "words",
  runs: [{ text }],
  level: 0,
  indent: 0,
  marker: null,
  quote: false,
  caption: false,
  tight: false,
  ...more,
});

const cell = (...runs: Run[]) => ({ kind: "text", runs });

const long = "これは本文の段落です。読みたい人に向けて、内容をきちんと伝えるための文章が続いていきます。".repeat(3);
const page = (article: string) => `<html><head><title>題名</title></head><body>
  <nav><a href="/">ホーム</a><a href="/list">一覧</a></nav>
  <main><article>${article}</article></main><footer>著作権表示</footer></body></html>`;

test("段落と改行を分ける", () => {
  const found = parseArticle("<p>一つ目\n  の文</p><div>二行の<br>文章<br><br>次の段落</div><p>  </p>");
  expect(found).toEqual([words("一つ目の文"), words("二行の"), words("文章", { tight: true }), words("次の段落")]);
  expect(texts("<p>two\n words  and\n日本語 mixed</p>")).toEqual(["two words and 日本語 mixed"]);
});

test("行が変わっても太字やリンクが続く", () => {
  const found = parseArticle("<p>前 <b>太い<br>字</b>と<a href='https://e.com/'> リンク</a></p><p><a href='javascript:x()'>何か</a></p>");
  expect(found.map((b) => (b.kind === "words" ? b.runs : []))).toEqual([
    [{ text: "前" }, { text: "太い", bold: true }],
    [{ text: "字", bold: true }, { text: "と" }, { text: "リンク", link: "https://e.com/" }],
    [{ text: "何か" }],
  ]);
  expect(texts("<p><a href='https://e.com'>a</a> b</p>")).toEqual(["a b"]);
});

test("箇条書き・引用・コード・表を読む", () => {
  const found = parseArticle(
    `<h2>見出し</h2><ol start="3"><li>三<ul><li><p>内側</p><p>続き</p></li></ul></li><li>四</li></ol>
    <blockquote><p>引用</p></blockquote><pre><code>fun a() {\n    b()\n}\n</code></pre><pre>a<br>b</pre>
    <table><tr><th>名前</th><th>値</th></tr><tr><td>甲</td><td><b>1</b><br>2</td></tr></table>
    <table><tr><td><p>段組み</p></td></tr></table><hr>`,
  );
  expect(found).toEqual([
    words("見出し", { level: 2 }),
    words("三", { indent: 1, marker: "3." }),
    words("内側", { indent: 2, marker: "・" }),
    words("続き", { indent: 2 }),
    words("四", { indent: 1, marker: "4." }),
    words("引用", { quote: true }),
    { kind: "code", text: "fun a() {\n    b()\n}" },
    { kind: "code", text: "a\nb" },
    {
      kind: "table",
      header: true,
      rows: [
        [[cell({ text: "名前" })], [cell({ text: "値" })]],
        [[cell({ text: "甲" })], [cell({ text: "1", bold: true }, { text: "\n" }, { text: "2" })]],
      ],
    },
    words("段組み"),
  ]);
});

test("表の中の画像も読む", () => {
  const found = parseArticle(
    `<table><tr><td><a href="/a"><img src="https://e.com/a.png" alt="地図" width="330" height="170"></a><p>説明</p><p>続き</p></td></tr>
    <tr><th>場所</th><td>海</td></tr></table>`,
  );
  const picture = { kind: "picture", url: "https://e.com/a.png", alt: "地図", width: 330, height: 170 };
  expect(found).toEqual([
    {
      kind: "table",
      header: false,
      rows: [
        [[picture, cell({ text: "説明" }, { text: "\n" }, { text: "続き" })]],
        [[cell({ text: "場所" })], [cell({ text: "海" })]],
      ],
    },
  ]);
});

test("ふりがなをかっこに入れる", () => {
  const ruby = "<ruby><rb>私</rb><rp>（</rp><rt>わたくし</rt><rp>）</rp></ruby>は<ruby>憚<rt>はば</rt></ruby>かる";
  expect(texts(ruby)).toEqual(["私（わたくし）は憚（はば）かる"]);
});

test("題名と同じ見出しは省く", () => {
  expect(parseArticle("<h1>今日の 記事！</h1><p>本文</p>", "今日の記事 - サイト")).toEqual([words("本文")]);
  expect(parseArticle("<h1>はじめに</h1><p>本文</p>", "今日の記事")).toHaveLength(2);
});

test("本文だけを取り出す", () => {
  const html = page(
    `<h1>題名</h1><p>${long}</p><p>${long}<br>${long}</p><script>alert(1)</script>` +
      "<p onclick='x()' style='color:red'>外字は<img class='gaiji' src='/g.png' alt='※(外字)'>、" +
      `<a href='/next'>次</a>と<a href='#top'>上</a>。${long}</p>`,
  );
  const body = extractArticle(html, "https://e.com/a")!;
  const found = texts(body.innerHTML);
  expect(found.filter((t) => /ホーム|著作権|alert/.test(t))).toEqual([]);
  expect(found).toContain(`外字は※(外字)、次と上。${long}`);
  expect(found.filter((t) => t === long)).toHaveLength(3);
  expect([...body.querySelectorAll("a")].map((a) => a.getAttribute("href"))).toEqual(["https://e.com/next"]);
  expect(body.outerHTML).not.toMatch(/style|onclick|class/);
  expect(extractArticle(page("<p>ログインしてください</p>"), "https://e.com/a")).toBeNull();
});

test("あとから読み込む画像の、本物のURLを使う", () => {
  const html = page(
    `<p>${long}</p><img data-src="/a.png" src="data:image/gif;base64,AAAA"><p>${long}</p>` +
      `<img src="data:image/gif;base64,AAAA"><noscript><img src="b.png"></noscript><p>${long}</p>` +
      `<img srcset="/c1.png 400w, /c2.png 800w"><p>${long}</p><img src="/dot.png" width="1"><img src="/d.svg">` +
      `<p>${long}</p><iframe src="https://www.youtube.com/embed/abc-1?x=1"></iframe><p>${long}</p>`,
  );
  const body = extractArticle(html.replace("<head>", '<head><base href="/base/">'), "https://e.com/a")!;
  expect([...body.querySelectorAll("img")].map((img) => img.getAttribute("src"))).toEqual([
    "https://e.com/a.png",
    "https://e.com/base/b.png",
    "https://e.com/c2.png",
  ]);
  expect(body.querySelector("a")?.getAttribute("href")).toBe("https://www.youtube.com/watch?v=abc-1");
});

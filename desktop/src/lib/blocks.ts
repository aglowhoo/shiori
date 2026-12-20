// 保存した本文のHTMLを、上から順に並べる部品に分ける。分け方はスマホ版（ArticleParser.kt）と同じ。
// 同期で届いたHTMLをそのまま画面に入れないので、何が書かれていても動き出すことはない。

/** 同じ見た目が続くひと続きの文字 */
export interface Run {
  text: string;
  bold?: boolean;
  italic?: boolean;
  code?: boolean;
  link?: string;
}

export interface Words {
  kind: "words";
  runs: Run[];
  /** 見出しの大きさ。1が最も大きく、本文は0 */
  level: number;
  /** 箇条書きの深さ */
  indent: number;
  /** 箇条書きの印（・や 1.） */
  marker: string | null;
  quote: boolean;
  caption: boolean;
  /** 前のかたまりから、段落を分けずに改行だけしている */
  tight: boolean;
}

export interface Picture {
  kind: "picture";
  url: string;
  alt: string;
  width: number | null;
  height: number | null;
}

/** 表のマスの中に、上から並べるもの */
export type CellPart = { kind: "text"; runs: Run[] } | Picture;

export type Block =
  | Words
  | Picture
  | { kind: "code"; text: string }
  /** 1マスだけの行は、表の幅いっぱいに置く */
  | { kind: "table"; rows: CellPart[][][]; header: boolean }
  | { kind: "rule" };

type Style = Omit<Run, "text">;
type Context = Pick<Words, "level" | "indent" | "quote" | "caption">;

const INLINE = new Set(
  ("span u s del ins small big sub sup mark font abbr time q label ruby rb rp rtc var dfn wbr bdi bdo tt data " +
    "picture source").split(" "),
);

const isJapanese = (c: string) => /^[\u3000-\u9fff\uf900-\ufaff\uff00-\uffef]/.test(c);

export const textOf = (runs: Run[]) => runs.map((run) => run.text).join("");

/** @param title 画面の一番上に出す題名。本文の最初にも同じ見出しがあれば省く */
export function parseArticle(html: string, title = ""): Block[] {
  const body = new DOMParser().parseFromString(html, "text/html").body;
  const blocks = new Parser().parse(body);
  const [first] = blocks;
  if (first?.kind !== "words" || first.level < 1 || first.level > 3) return blocks;
  const letters = (text: string) => text.replace(/[^\p{L}\p{Nd}]/gu, "");
  const heading = letters(textOf(first.runs));
  return heading.length > 3 && letters(title).includes(heading) ? blocks.slice(1) : blocks;
}

class Parser {
  #blocks: Block[] = [];
  #line = new Line();
  #style: Style = {};
  /** 次の文章を、前の段落とくっつけて置く */
  #tight = false;
  #marker: string | null = null;
  #context: Context = { level: 0, indent: 0, quote: false, caption: false };

  parse(body: Element): Block[] {
    this.#children(body);
    this.#flush();
    // 中身がなくなった区切り線が、先頭や末尾に残ることがある
    const isContent = (block: Block) => block.kind !== "rule";
    return this.#blocks.slice(this.#blocks.findIndex(isContent), this.#blocks.findLastIndex(isContent) + 1);
  }

  #children(element: Element) {
    for (const node of element.childNodes) {
      if (node.nodeType === Node.TEXT_NODE) this.#line.append(node.nodeValue ?? "", this.#style);
      else if (node.nodeType === Node.ELEMENT_NODE) this.#visit(node as Element);
    }
  }

  #visit(element: Element) {
    const name = element.localName;
    const into = (change: Partial<Context>) => this.#within(change, () => this.#children(element));
    switch (name) {
      case "br":
        // 2つ続いた改行は段落の切れ目、1つなら行を変えるだけ
        this.#tight = this.#flush();
        return;
      case "b":
      case "strong":
        return this.#styled({ bold: true }, element);
      case "i":
      case "em":
      case "cite": {
        // 日本語には斜体がなく、読みにくくなるので太字にする（青空文庫の傍点など）
        const japanese = [...(element.textContent ?? "")].some(isJapanese);
        return this.#styled(japanese ? { bold: true } : { italic: true }, element);
      }
      case "code":
      case "kbd":
      case "samp":
        return this.#styled({ code: true }, element);
      case "a": {
        const link = element.getAttribute("href") ?? "";
        return this.#styled(/^https?:/i.test(link) ? { link } : {}, element);
      }
      case "rt": {
        const closed = element.parentElement?.querySelector("rp") != null;
        if (!closed) this.#line.append("（", this.#style);
        this.#children(element);
        if (!closed) this.#line.append("）", this.#style);
        return;
      }
      case "h1":
      case "h2":
      case "h3":
      case "h4":
      case "h5":
      case "h6":
        return into({ level: Math.min(Number(name[1]), 4) });
      case "blockquote":
        return into({ quote: true });
      case "figcaption":
      case "caption":
        return into({ caption: true });
      case "ul":
      case "ol":
        return this.#list(element, name === "ol");
      case "dt":
      case "summary":
        return this.#within({}, () => this.#styled({ bold: true }, element));
      case "dd":
        return into({ indent: this.#context.indent + 1 });
      case "pre":
        return this.#separate(() => {
          const text = codeText(element).replace(/^\n+/, "").trimEnd();
          if (text) this.#blocks.push({ kind: "code", text });
        });
      case "hr":
        return this.#separate(() => {
          if (this.#blocks.at(-1)?.kind !== "rule") this.#blocks.push({ kind: "rule" });
        });
      case "img":
        return this.#picture(element);
      case "table":
        return this.#table(element);
      default:
        return INLINE.has(name) ? this.#children(element) : into({});
    }
  }

  #styled(style: Style, element: Element) {
    const before = this.#style;
    this.#style = { ...before, ...style };
    this.#children(element);
    this.#style = before;
  }

  #within(change: Partial<Context>, work: () => void) {
    this.#separate(() => {
      const before = this.#context;
      this.#context = { ...before, ...change };
      work();
      this.#flush();
      this.#context = before;
    });
  }

  #separate(work: () => void) {
    this.#flush();
    this.#tight = false;
    work();
    this.#tight = false;
  }

  #list(element: Element, ordered: boolean) {
    const start = Number.parseInt(element.getAttribute("start") ?? "", 10);
    let number = Number.isNaN(start) ? 1 : start;
    this.#within({ indent: this.#context.indent + 1 }, () => {
      for (const item of element.children) {
        if (item.localName !== "li") {
          this.#visit(item);
          continue;
        }
        this.#marker = ordered ? `${number++}.` : "・";
        this.#within({}, () => this.#children(item));
        this.#marker = null;
      }
    });
  }

  #picture(element: Element) {
    const url = element.getAttribute("src") ?? "";
    if (!/^https?:/i.test(url)) return;
    const size = (name: string) => Number.parseInt(element.getAttribute(name) ?? "", 10) || null;
    this.#separate(() =>
      this.#blocks.push({
        kind: "picture",
        url,
        alt: (element.getAttribute("alt") ?? "").trim(),
        width: size("width"),
        height: size("height"),
      }),
    );
  }

  #table(element: Element) {
    const cells = (row: Element) => [...row.children].filter((c) => c.localName === "td" || c.localName === "th");
    const rows = [...element.querySelectorAll("tr")].map(cells).filter((row) => row.length > 0);
    // 段組みのために表を使っているページは、中身を順に読む
    const nested = element.querySelector("table, td pre, td ul, td ol, td h2, td h3") != null;
    if (nested || rows.every((row) => row.length === 1)) return this.#within({}, () => this.#children(element));
    const caption = element.querySelector("caption");
    if (caption) this.#visit(caption);
    this.#separate(() =>
      this.#blocks.push({
        kind: "table",
        rows: rows.map((row) => row.map(cellParts)),
        header: rows[0]!.every((cell) => cell.localName === "th"),
      }),
    );
  }

  /** たまった文章を1つのかたまりにする。空なら何もせず false */
  #flush(): boolean {
    const runs = this.#line.finish();
    this.#line = new Line();
    if (runs.length === 0) return false;
    const tight = this.#tight && this.#blocks.at(-1)?.kind === "words";
    this.#blocks.push({ kind: "words", runs, ...this.#context, marker: this.#marker, tight });
    this.#marker = null;
    this.#tight = false;
    return true;
  }
}

/** マスの中の文章と画像。続いた文章は、改行でつないで1つにする */
function cellParts(cell: Element): CellPart[] {
  const parts: CellPart[] = [];
  for (const block of new Parser().parse(cell)) {
    const last = parts.at(-1);
    if (block.kind === "picture") parts.push(block);
    else if (block.kind !== "words") continue;
    else if (last?.kind === "text") last.runs.push({ text: "\n" }, ...block.runs);
    else parts.push({ kind: "text", runs: block.runs });
  }
  return parts;
}

function codeText(element: Element): string {
  const copy = element.cloneNode(true) as Element;
  copy.querySelectorAll("br").forEach((br) => br.replaceWith("\n"));
  return copy.textContent ?? "";
}

/** 1つのかたまりになるまで文字をためる */
class Line {
  #runs: Run[] = [];
  #style: Style | null = null;
  #space = false;

  /** HTMLの改行や続いた空白は1つの空白として扱う。ただし和文の間には空白を入れない */
  append(raw: string, style: Style) {
    for (const c of raw) {
      if (" \n\r\t\f".includes(c)) {
        this.#space = true;
        continue;
      }
      if (c === "\u200b" || c === "\ufeff") continue;
      const last = this.#runs.at(-1);
      if (this.#space && last && !(isJapanese(last.text.at(-1)!) && isJapanese(c))) {
        // リンクの下線が、後ろの空白まで伸びないようにする
        if (last.link && style.link !== last.link) this.#push(" ", {});
        else last.text += " ";
      }
      this.#space = false;
      this.#push(c, style);
    }
  }

  #push(c: string, style: Style) {
    const last = this.#runs.at(-1);
    if (last && this.#style === style) last.text += c;
    else this.#runs.push({ ...style, text: c });
    this.#style = style;
  }

  finish(): Run[] {
    // 字下げの全角空白は残す。文字のない行は捨てる
    while (this.#runs.length > 0) {
      const last = this.#runs.at(-1)!;
      last.text = last.text.trimEnd();
      if (last.text) break;
      this.#runs.pop();
    }
    return this.#runs;
  }
}

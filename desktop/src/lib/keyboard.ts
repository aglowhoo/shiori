import { library } from "./library.svelte";

type Arrow = "ArrowLeft" | "ArrowRight" | "ArrowUp" | "ArrowDown" | "Home" | "End";

const cards = () => [...document.querySelectorAll<HTMLElement>(".card")];

/** 文字を打つ欄の中では、アプリの操作より入力を優先する */
export const isTyping = (target: EventTarget | null) =>
  target instanceof Element && target.closest("input, textarea, select") !== null;

/** 矢印キーの先のカード。上下は、いちばん近い列の、いちばん近いものを選ぶ */
export function nextCard(rects: { left: number; top: number }[], from: number, key: Arrow): number {
  const last = rects.length - 1;
  if (from < 0) return 0;
  if (key === "Home") return 0;
  if (key === "End") return last;
  if (key === "ArrowLeft") return Math.max(0, from - 1);
  if (key === "ArrowRight") return Math.min(last, from + 1);
  const here = rects[from]!;
  const away = ({ left, top }: { left: number; top: number }) => {
    const down = key === "ArrowDown" ? top - here.top : here.top - top;
    return { down, aside: Math.abs(left - here.left) };
  };
  let best = from;
  rects.forEach((rect, i) => {
    const [a, b] = [away(rect), away(rects[best]!)];
    if (a.down > 0 && (best === from || a.aside < b.aside || (a.aside === b.aside && a.down < b.down))) best = i;
  });
  return best;
}

function moveTo(key: Arrow, extend: boolean) {
  const all = cards();
  if (all.length === 0) return;
  const from = library.shown.findIndex((b) => b.id === library.current);
  const places = all.map((card) => ({ left: card.offsetLeft, top: card.offsetTop }));
  const to = nextCard(places, from, key);
  library.click(library.shown[to]!.id, { ctrlKey: false, shiftKey: extend });
  all[to]!.focus();
}

async function removeChosen() {
  const ids = library.chosen.map((b) => b.id);
  if (ids.length === 0) return;
  const at = library.shown.findIndex((b) => b.id === ids[0]);
  await library.remove(ids);
  // 続けて矢印キーで動けるよう、消したところの近くに残る
  const next = library.shown[Math.min(at, library.shown.length - 1)];
  library.current = next?.id ?? null;
  requestAnimationFrame(() => cards()[library.shown.findIndex((b) => b.id === next?.id)]?.focus());
}

export function focusSearch() {
  const input = document.querySelector<HTMLInputElement>("input[type=search]");
  input?.focus();
  input?.select();
}

/** 一覧を見ているときのキーボード操作 */
export function onListKey(event: KeyboardEvent) {
  const { key, shiftKey } = event;
  const command = event.ctrlKey && !event.altKey && !event.metaKey;
  if (command && key.toLowerCase() === "f") focusSearch();
  else if (event.isComposing) return;
  else if (isTyping(event.target)) {
    // 検索の欄からは、下矢印かEnterで結果へ移れる
    const searching = (event.target as Element).matches("input[type=search]");
    if (!searching || (key !== "ArrowDown" && key !== "Enter")) return;
    library.clearSelection();
    moveTo("Home", false);
  } else if (command && key.toLowerCase() === "a") library.selectAll();
  else if (command && key.toLowerCase() === "z") void library.undo();
  else if (event.ctrlKey || event.altKey || event.metaKey) return;
  else if (key === "/") focusSearch();
  else if (key === "Escape") library.clearSelection();
  else if (key === "Delete") void removeChosen();
  else if (key === "Enter") {
    // ボタンの上では、そのボタンを押す
    const [only, ...others] = library.chosen;
    if ((event.target as Element).closest("button, a") || !only || others.length > 0) return;
    void library.open(only.url);
  } else if (/^(Arrow(Left|Right|Up|Down)|Home|End)$/.test(key)) moveTo(key as Arrow, shiftKey);
  else return;
  event.preventDefault();
}

/** 画面の読み直しや印刷など、アプリには要らないブラウザの操作 */
export function isBrowserKey({ key, ctrlKey }: KeyboardEvent): boolean {
  return ["F3", "F5", "F7"].includes(key) || (ctrlKey && ["r", "p", "g", "u", "j"].includes(key.toLowerCase()));
}

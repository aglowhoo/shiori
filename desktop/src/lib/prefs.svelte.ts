import { getCurrentWindow } from "@tauri-apps/api/window";

/** 一覧の並べ方。名前と見た目はスマホ版（CardStyle）と同じ */
export const LAYOUTS = ["natural", "uniform", "headline"] as const;
export const THEMES = ["system", "light", "dark"] as const;
export type Layout = (typeof LAYOUTS)[number];
export type Theme = (typeof THEMES)[number];

function read<T extends string>(name: string, known: readonly T[], initial: T): T {
  const saved = localStorage.getItem(name);
  return known.find((value) => value === saved) ?? initial;
}

/** このパソコンだけの設定。画面を描く前に読めるよう、データベースではなく画面の側に置く */
class Prefs {
  #layout = $state<Layout>(read("layout", LAYOUTS, "uniform"));
  #theme = $state<Theme>(read("theme", THEMES, "system"));

  constructor() {
    if (this.#theme !== "system") this.#applyTheme();
  }

  get layout() {
    return this.#layout;
  }
  set layout(layout) {
    this.#layout = layout;
    localStorage.setItem("layout", layout);
  }

  get theme() {
    return this.#theme;
  }
  set theme(theme) {
    this.#theme = theme;
    localStorage.setItem("theme", theme);
    this.#applyTheme();
  }

  #applyTheme() {
    const fixed = this.#theme === "system" ? null : this.#theme;
    document.documentElement.style.colorScheme = fixed ?? "";
    // 窓の上の帯も合わせる
    getCurrentWindow().setTheme(fixed).catch(console.error);
  }
}

export const prefs = new Prefs();

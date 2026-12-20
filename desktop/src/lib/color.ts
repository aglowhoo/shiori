import type { Bookmark } from "./api";
import { hostOf } from "./text";

// 色の決め方はスマホ版（Theme.kt と SiteColor.kt）と同じ

type Rgb = [number, number, number];

/** フォルダの色。保存されるのは並び順の番号なので、途中に挿入せず末尾に足すこと */
export const FOLDER_COLORS = [
  { name: "茜", value: "#c02c3a" },
  { name: "山吹", value: "#f5b32e" },
  { name: "若竹", value: "#3fa37a" },
  { name: "露草", value: "#2672c4" },
  { name: "藤", value: "#7e62b8" },
  { name: "桃", value: "#ee8fa8" },
  { name: "藍", value: "#2b4c7e" },
  { name: "胡桃", value: "#7d6a55" },
] as const;

const wrap = (i: number, size: number) => ((i % size) + size) % size;

export const folderColor = (index: number) => FOLDER_COLORS[wrap(index, FOLDER_COLORS.length)]!.value;

const parse = (hex: string): Rgb => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)) as Rgb;

function luminance(rgb: Rgb): number {
  const [r, g, b] = rgb.map((v) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  }) as Rgb;
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: Rgb, b: Rgb): number {
  const [low, high] = [luminance(a), luminance(b)].sort((x, y) => x - y) as [number, number];
  return (high + 0.05) / (low + 0.05);
}

/** 背景色の上で読みやすいほうの文字色 */
export const contentOn = (hex: string) =>
  contrast([255, 255, 255], parse(hex)) >= contrast(parse("#14213a"), parse(hex)) ? "#ffffff" : "#14213a";

function hslOf([r255, g255, b255]: Rgb): [number, number, number] {
  const [r, g, b] = [r255 / 255, g255 / 255, b255 / 255];
  const max = Math.max(r, g, b);
  const d = max - Math.min(r, g, b);
  const l = max - d / 2;
  if (d === 0) return [0, 0, l];
  const hue = max === r ? (g - b) / d : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return [(hue * 60 + 360) % 360, d / (1 - Math.abs(2 * l - 1)), l];
}

function rgbOf(h: number, s: number, l: number): Rgb {
  const a = s * Math.min(l, 1 - l);
  return [0, 8, 4].map((n) => {
    const k = (n + h / 30) % 12;
    return Math.round((l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1))) * 255);
  }) as Rgb;
}

const CALM = ["#2f6f73", "#5a5589", "#44678c", "#6e5a46", "#566b45", "#77516a"];

/** Kotlinの hashCode と同じ値。スマホ版と同じサイトが同じ色になるようにする */
function hash(text: string): number {
  let h = 0;
  for (let i = 0; i < text.length; i++) h = (Math.imul(h, 31) + text.charCodeAt(i)) | 0;
  return h;
}

/** 題名の表紙の色。白い文字が読めて、栞より目立たない濃さに整える */
export function coverColor(b: Bookmark): string {
  const site: Rgb =
    b.siteColor === null
      ? parse(CALM[wrap(hash(hostOf(b.url)), CALM.length)]!)
      : [(b.siteColor >> 16) & 255, (b.siteColor >> 8) & 255, b.siteColor & 255];
  const [h, s, l] = hslOf(site);
  let light = Math.min(Math.max(l, 0.24), 0.4);
  let rgb = rgbOf(h, Math.min(s, 0.5), light);
  while (contrast([255, 255, 255], rgb) < 5.5) rgb = rgbOf(h, Math.min(s, 0.5), (light -= 0.01));
  return `rgb(${rgb.join(" ")})`;
}

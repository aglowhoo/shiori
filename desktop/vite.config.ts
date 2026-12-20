import { svelte } from "@sveltejs/vite-plugin-svelte";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [svelte()],
  clearScreen: false,
  server: { port: 1420, strictPort: true, watch: { ignored: ["**/src-tauri/**", "**/dev-data/**"] } },
  // 使うのは、Windowsに入っている新しいWebView2だけ。123からは light-dark() がそのまま使えて、配色を部分ごとに変えられる
  build: { target: "chrome123" },
  test: { environment: "jsdom" },
});

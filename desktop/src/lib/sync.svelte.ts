import { listen } from "@tauri-apps/api/event";
import { api, type SyncState } from "./api";
import { library } from "./library.svelte";

const FAILURES = {
  offline: "インターネットにつながっていないため、同期できませんでした。つながったら同期します。",
  signInExpired: "ログインの期限が切れました。もう一度ログインしてください。",
  newerApp: "新しい版のShioriで保存されたデータがあります。アプリを更新してください。",
  other: "同期できませんでした。しばらくしてから「今すぐ同期」を押してください。",
};

class Sync {
  state = $state.raw<SyncState>({ account: null, lastSync: null, status: "idle", problem: null, detail: null });

  /** 棚の下に出す短い文 */
  readonly summary = $derived.by(() => {
    const { account, status, problem, lastSync } = this.state;
    if (status === "signingIn") return "ログインしています…";
    if (!account) return "Googleで同期";
    if (status === "running") return "同期しています…";
    if (problem === "offline") return "つながっていません";
    if (problem === "signInExpired") return "ログインが必要です";
    if (status === "failed") return "同期できませんでした";
    return lastSync ? "同期済み" : "まだ同期していません";
  });

  readonly failure = $derived.by(() => {
    const { account, status, problem } = this.state;
    if (status !== "failed") return null;
    return account ? FAILURES[problem ?? "other"] : "ログインできませんでした。もう一度お試しください。";
  });

  /** 裏で進む同期の様子と、届いた変更を画面に映す */
  watch(): () => void {
    const stops = [
      listen<SyncState>("sync", (event) => (this.state = event.payload)),
      listen("library", () => library.reload().catch(console.error)),
      listen<Parameters<typeof library.offer>[0]>("choice", (event) => library.offer(event.payload)),
      listen<{ from: string; to: string }>("merged", (event) => library.merged(event.payload).catch(console.error)),
    ];
    api.syncState().then((state) => (this.state = state), console.error);
    return () => stops.forEach((stop) => stop.then((stop) => stop()));
  }

  async signOut() {
    try {
      await api.signOut();
    } catch (e) {
      console.error(e);
      library.notify({ text: `ログアウトできませんでした（${e}）` });
    }
  }
}

export const sync = new Sync();

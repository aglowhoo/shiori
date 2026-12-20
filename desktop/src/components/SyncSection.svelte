<!-- Googleでのログインと、同期の様子 -->
<script lang="ts">
  import { onMount } from "svelte";
  import { api } from "../lib/api";
  import { sync } from "../lib/sync.svelte";
  import { timeAgo } from "../lib/text";

  let confirming = $state(false);
  const signingIn = $derived(sync.state.status === "signingIn");
  const running = $derived(sync.state.status === "running");
  const expired = $derived(sync.state.problem === "signInExpired");

  // 「3分前」などが古くならないよう、ときどき書き直す
  let tick = $state(0);
  onMount(() => {
    const timer = setInterval(() => tick++, 30_000);
    return () => clearInterval(timer);
  });
  const last = $derived.by(() => {
    void tick;
    const at = sync.state.lastSync;
    return at ? `最後の同期：${timeAgo(at)}` : "まだ同期していません";
  });
</script>

{#if signingIn}
  <p>ブラウザでGoogleにログインしてください。終わると、ここに戻ります。</p>
  <div class="actions">
    <button class="text-button" onclick={() => api.cancelSignIn()}>ログインをやめる</button>
  </div>
{:else if sync.state.account && confirming}
  <p>ログアウトしますか？　このパソコンのブックマークは残ります。ほかの端末とはそろわなくなります。</p>
  <div class="actions">
    <button class="text-button" onclick={() => (confirming = false)}>キャンセル</button>
    <button
      class="wide-button"
      onclick={async () => {
        await sync.signOut();
        confirming = false;
      }}>ログアウト</button
    >
  </div>
{:else if sync.state.account}
  <p class="account">{sync.state.account}</p>
  {#if sync.failure}
    <p class="error" title={sync.state.detail}>{sync.failure}</p>
  {:else}
    <p class="quiet">{running ? "同期しています…" : last}</p>
  {/if}
  <div class="actions">
    <button class="text-button out" onclick={() => (confirming = true)}>ログアウト</button>
    {#if expired}
      <button class="wide-button" onclick={() => api.signIn()}>もう一度ログイン</button>
    {:else}
      <button class="wide-button" disabled={running} onclick={() => api.syncNow()}>今すぐ同期</button>
    {/if}
  </div>
{:else}
  <p>
    Googleアカウントでログインすると、スマホなどほかの端末とブックマークをそろえられます。保存先は、あなたのGoogleドライブの中にある、Shioriだけが使う見えない場所です。
  </p>
  {#if sync.failure}<p class="error" title={sync.state.detail}>{sync.failure}</p>{/if}
  <div class="actions">
    <button class="wide-button" onclick={() => api.signIn()}>Googleでログイン</button>
  </div>
{/if}

<style>
  .account {
    font-weight: 700;
    overflow-wrap: anywhere;
    user-select: text;
  }

  .quiet {
    margin-top: 4px;
    color: var(--ink-soft);
  }

  .error {
    margin-top: 8px;
    color: var(--error);
  }

  .actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 14px;
  }

  .out {
    margin-right: auto;
    margin-left: -12px;
  }
</style>

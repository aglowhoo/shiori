<script lang="ts">
  import { readText } from "@tauri-apps/plugin-clipboard-manager";
  import { onMount } from "svelte";
  import { library, UNSORTED } from "../lib/library.svelte";
  import Modal from "./Modal.svelte";

  let { onclose }: { onclose: () => void } = $props();

  const folderId = library.folder?.id ?? null;
  let text = $state("");
  let unreadable = $state(false);
  let input: HTMLInputElement;

  // コピーしたばかりのURLがあれば、最初から入れておく
  onMount(async () => {
    const copied = (await readText().catch(() => "")).trim();
    if (text === "" && /^https?:\/\/\S+$/i.test(copied)) {
      text = copied;
      requestAnimationFrame(() => input.select());
    }
  });

  async function submit(event: SubmitEvent) {
    event.preventDefault();
    if (await library.add(text, folderId)) onclose();
    else unreadable = true;
  }
</script>

<Modal title="URLを追加" {onclose}>
  <form onsubmit={submit}>
    <p class="quiet">{library.nameOf(folderId ?? UNSORTED)}に入ります</p>
    <!-- svelte-ignore a11y_autofocus -->
    <input
      bind:this={input}
      class="field"
      aria-label="URL"
      placeholder="https://"
      spellcheck="false"
      autofocus
      bind:value={text}
      oninput={() => (unreadable = false)}
    />
    {#if unreadable}
      <p class="error" role="alert">URLとして読み取れません。「example.com/page」のように入力してください。</p>
    {/if}
    <div class="actions">
      <button type="button" class="text-button" onclick={onclose}>キャンセル</button>
      <button class="wide-button" disabled={!text.trim()}>追加</button>
    </div>
  </form>
</Modal>

<style>
  .quiet {
    margin-bottom: 10px;
    color: var(--ink-soft);
  }

  .error {
    margin-top: 8px;
    font-size: 12px;
    color: var(--error);
  }

  .actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 22px;
  }
</style>

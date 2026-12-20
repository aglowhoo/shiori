<script lang="ts">
  import type { Snippet } from "svelte";
  import Icon from "./Icon.svelte";

  interface Props {
    title: string;
    width?: number;
    /** 右上に閉じるボタンを出す。下に「キャンセル」などがないとき */
    closable?: boolean;
    children: Snippet;
    onclose: () => void;
  }
  let { title, width = 420, closable = false, children, onclose }: Props = $props();

  const show = (dialog: HTMLDialogElement) => dialog.showModal();
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions -->
<dialog
  {@attach show}
  {onclose}
  aria-label={title}
  style:width="{width}px"
  onclick={(e) => {
    if (e.target === e.currentTarget) onclose();
  }}
>
  <div>
    <header>
      <h2>{title}</h2>
      {#if closable}
        <button class="icon-button" title="閉じる（Esc）" aria-label="閉じる" onclick={onclose}><Icon name="close" /></button>
      {/if}
    </header>
    {@render children()}
  </div>
</dialog>

<style>
  dialog {
    padding: 0;
    border: 0;
    border-radius: 16px;
    color: var(--ink);
    background: var(--sheet);
  }

  dialog::backdrop {
    background: rgb(10 17 32 / 0.5);
  }

  div {
    padding: 24px;
  }

  header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 16px;
  }

  .icon-button {
    margin: -4px -8px -4px 0;
  }

  h2 {
    font-size: 19px;
  }
</style>

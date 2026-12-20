<!-- カードを右クリックしたときのメニュー。選んでいるものすべてに効く -->
<script lang="ts">
  import { tick } from "svelte";
  import { articles, canSave } from "../lib/articles.svelte";
  import { folderColor } from "../lib/color";
  import { library } from "../lib/library.svelte";
  import Icon from "./Icon.svelte";

  let { x, y, onclose }: { x: number; y: number; onclose: () => void } = $props();

  const chosen = library.chosen;
  const ids = chosen.map((b) => b.id);
  const [only] = chosen.length === 1 ? chosen : [];
  const unsaved = chosen.filter((b) => canSave(b) && !b.hasArticle);
  const count = only ? "" : `${ids.length}件を`;

  let moving = $state(false);
  let menu: HTMLElement;
  const before = document.activeElement as HTMLElement | null;

  function show(element: HTMLElement) {
    menu = element;
    element.showPopover();
    place();
    element.querySelector("button")?.focus();
  }

  /** 画面の外にはみ出さないように置く */
  function place() {
    const { offsetWidth: w, offsetHeight: h } = menu;
    menu.style.left = `${Math.max(8, Math.min(x, innerWidth - w - 8))}px`;
    menu.style.top = `${Math.max(8, Math.min(y, innerHeight - h - 8))}px`;
  }

  function choose(work: () => unknown) {
    menu.hidePopover();
    void work();
  }

  async function showFolders() {
    moving = true;
    await tick();
    place();
    menu.querySelector("button")?.focus();
  }

  function keydown(event: KeyboardEvent) {
    const items = [...menu.querySelectorAll<HTMLElement>("button")];
    const at = items.indexOf(document.activeElement as HTMLElement);
    if (event.key === "ArrowDown") items[(at + 1) % items.length]?.focus();
    else if (event.key === "ArrowUp") items.at(at <= 0 ? -1 : at - 1)?.focus();
    else if (event.key === "Tab") menu.hidePopover();
    else return;
    event.preventDefault();
  }
</script>

<div
  class="menu"
  role="menu"
  tabindex="-1"
  popover="auto"
  {@attach show}
  onkeydown={keydown}
  oncontextmenu={(e) => e.preventDefault()}
  ontoggle={(e) => {
    if (e.newState !== "closed") return;
    if (before?.isConnected && document.activeElement === document.body) before.focus();
    onclose();
  }}
>
  {#if moving}
    <button role="menuitem" onclick={() => choose(() => library.move(ids, null))}>未整理</button>
    {#each library.tree.branches as { folder, depth } (folder.id)}
      <button
        role="menuitem"
        style:padding-left="{14 + depth * 16}px"
        onclick={() => choose(() => library.move(ids, folder.id))}
      >
        <span class="mark" style:background={folderColor(folder.colorIndex)}></span><span class="name">{folder.name}</span>
      </button>
    {/each}
  {:else}
    {#if only}
      <button role="menuitem" onclick={() => choose(() => library.open(only.url))}>
        <Icon name="open" size={17} />ページを開く
      </button>
    {/if}
    {#if only?.hasArticle}
      <button role="menuitem" onclick={() => choose(() => (articles.reading = only.id))}>
        <Icon name="read" size={17} />本文を読む
      </button>
    {:else if unsaved.length > 0}
      <button role="menuitem" onclick={() => choose(() => articles.saveAll(unsaved))}>
        <Icon name="keep" size={17} />本文を保存
      </button>
    {/if}
    <button role="menuitem" onclick={() => choose(() => library.copyUrls(chosen))}>
      <Icon name="copy" size={17} />URLをコピー
    </button>
    <button role="menuitem" onclick={showFolders}><Icon name="move" size={17} />{count}フォルダへ移す…</button>
    <hr />
    <button role="menuitem" onclick={() => choose(() => library.remove(ids))}>
      <Icon name="trash" size={17} />{count}削除
    </button>
  {/if}
</div>

<style>
  .menu {
    position: fixed;
    inset: auto;
    min-width: 200px;
    max-width: 300px;
    max-height: calc(100vh - 16px);
    margin: 0;
    padding: 6px;
    overflow-y: auto;
    border: 1px solid var(--line);
    border-radius: 12px;
    color: var(--ink);
    background: var(--sheet);
    box-shadow: 0 8px 28px rgb(10 17 32 / 0.28);
  }

  button {
    display: flex;
    align-items: center;
    gap: 10px;
    width: 100%;
    min-height: 34px;
    padding: 0 14px 0 10px;
    border-radius: 8px;
    text-align: left;
  }

  button:hover,
  button:focus-visible {
    outline: none;
    background: var(--well);
  }

  .mark {
    flex: none;
    width: 8px;
    height: 16px;
    clip-path: polygon(0 0, 100% 0, 100% 100%, 50% 75%, 0 100%);
  }

  .name {
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  hr {
    margin: 5px 10px;
    border: 0;
    border-top: 1px solid var(--line);
  }
</style>

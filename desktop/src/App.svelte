<script lang="ts">
  import { getCurrentWindow } from "@tauri-apps/api/window";
  import { onMount } from "svelte";
  import AddDialog from "./components/AddDialog.svelte";
  import Card from "./components/Card.svelte";
  import CardMenu from "./components/CardMenu.svelte";
  import Detail from "./components/Detail.svelte";
  import FolderDialog from "./components/FolderDialog.svelte";
  import Icon from "./components/Icon.svelte";
  import Reader from "./components/Reader.svelte";
  import SettingsDialog from "./components/SettingsDialog.svelte";
  import Several from "./components/Several.svelte";
  import Shelf from "./components/Shelf.svelte";
  import { articles } from "./lib/articles.svelte";
  import { isBrowserKey, isTyping, onListKey } from "./lib/keyboard";
  import { ALL, library } from "./lib/library.svelte";
  import { masonry } from "./lib/masonry";
  import { prefs } from "./lib/prefs.svelte";
  import { sync } from "./lib/sync.svelte";
  import { mayHaveUrls, urlsIn } from "./lib/transfer";
  import { saveAll } from "./lib/unsaved";

  let dialog = $state<"add" | "newFolder" | "editFolder" | "settings" | "sync" | null>(null);
  const close = () => (dialog = null);
  const reading = $derived(library.bookmarks.find((b) => b.id === articles.reading));

  onMount(() => {
    library.reload().catch((e) => library.notify({ text: `ブックマークを読み込めませんでした（${e}）` }));
    const stopSync = sync.watch();
    // 書きかけの内容を保存してから閉じる
    const unlisten = getCurrentWindow().onCloseRequested(async () => {
      await saveAll().catch(console.error);
    });
    return () => {
      stopSync();
      unlisten.then((stop) => stop());
    };
  });

  /** 一覧の上に、何も開いていない */
  const listing = $derived(!dialog && !reading && !library.menu);
  /** 外からURLがドラッグされてきている */
  let arriving = $state(false);

  /** ブラウザのメニュー（再読み込みなど）は出さない。入力欄の貼り付けと、本文のコピーは残す */
  function contextmenu(event: MouseEvent) {
    const target = event.target as Element;
    const copying = target.closest(".reader") && !getSelection()?.isCollapsed;
    if (!copying && !target.closest("input, textarea")) event.preventDefault();
  }

  function keydown(event: KeyboardEvent) {
    if (isBrowserKey(event)) event.preventDefault();
    else if (listing && !event.defaultPrevented) onListKey(event);
  }

  function paste(event: ClipboardEvent) {
    if (!listing || isTyping(event.target)) return;
    const urls = urlsIn(event.clipboardData);
    if (urls.length > 0) library.addUrls(urls, library.folder?.id ?? null);
  }

  function dragover(event: DragEvent) {
    // 落とされたページやファイルが、アプリの代わりに開いてしまわないようにする
    if (isTyping(event.target) || library.dragging.length > 0) return;
    const wanted = listing && mayHaveUrls(event.dataTransfer);
    // 左の栞の上なら、栞が受け取る
    arriving = wanted && !event.defaultPrevented;
    event.preventDefault();
    if (event.dataTransfer) event.dataTransfer.dropEffect = wanted ? "copy" : "none";
  }

  function drop(event: DragEvent) {
    const wanted = arriving;
    arriving = false;
    // 左の栞に落としたものは、栞が受け取っている
    if (event.defaultPrevented || isTyping(event.target)) return;
    event.preventDefault();
    const urls = wanted ? urlsIn(event.dataTransfer) : [];
    if (urls.length > 0) library.addUrls(urls, library.folder?.id ?? null);
    else if (wanted) library.notify({ text: "URLが見つかりませんでした" });
  }
</script>

<svelte:window
  oncontextmenu={contextmenu}
  onkeydown={keydown}
  onpaste={paste}
  ondragover={dragover}
  ondragleave={(e) => {
    if (!e.relatedTarget) arriving = false;
  }}
  ondrop={drop}
/>

<div class="columns" inert={reading !== undefined}>
  <Shelf onnewfolder={() => (dialog = "newFolder")} onsettings={(atSync) => (dialog = atSync ? "sync" : "settings")} />

  <main class:arriving>
    <header>
      <h1>{library.placeName}</h1>
      {#if library.folder}
        <button class="icon-button" title="フォルダを編集" aria-label="フォルダを編集" onclick={() => (dialog = "editFolder")}>
          <Icon name="edit" />
        </button>
      {/if}
      <label class="search">
        <Icon name="search" size={18} />
        <input
          type="search"
          aria-label="検索"
          placeholder={library.place === ALL ? "検索" : `${library.placeName}の中を検索`}
          value={library.query}
          oninput={(e) => library.search(e.currentTarget.value)}
        />
      </label>
      <button class="icon-button add" title="URLを追加" aria-label="URLを追加" onclick={() => (dialog = "add")}>
        <Icon name="plus" />
      </button>
    </header>

    {#if library.shown.length > 0}
      <!-- 何もないところを押したら、選択をやめる -->
      <!-- svelte-ignore a11y_click_events_have_key_events -->
      <div
        class="grid {prefs.layout}"
        {@attach prefs.layout === "natural" && masonry}
        role="listbox"
        aria-label="ブックマーク"
        aria-multiselectable="true"
        tabindex="-1"
        onclick={(e) => {
          if (e.target === e.currentTarget) library.clearSelection();
        }}
      >
        {#each library.shown as bookmark (bookmark.id)}
          <Card {bookmark} />
        {/each}
      </div>
    {:else if library.loaded}
      <p class="empty">
        {#if library.query}
          「{library.query}」に合うものはありません
        {:else if library.bookmarks.length === 0}
          右上の ＋ から、読みたいページのURLを追加できます
        {:else}
          まだ何も入っていません。カードを左の栞へドラッグすると移せます
        {/if}
      </p>
    {/if}
  </main>

  <aside aria-label="詳細" class:filled={library.chosen.length > 0}>
    {#if library.chosen.length > 1}
      <Several />
    {:else if library.chosen[0]}
      {#key library.chosen[0].id}
        <Detail bookmark={library.chosen[0]} />
      {/key}
    {:else}
      <p class="empty">カードを選ぶと、ここにメモやタグが出ます</p>
    {/if}
  </aside>
</div>

{#if reading}
  {#key reading.id}
    <Reader bookmark={reading} onclose={() => (articles.reading = null)} />
  {/key}
{/if}

{#if library.menu}
  <CardMenu {...library.menu} onclose={() => (library.menu = null)} />
{/if}

{#if library.notice}
  <div class="notice" class:centered={reading !== undefined} role="status">
    {library.notice.text}
    {#if library.notice.undo}<button onclick={() => library.undo()}>元に戻す</button>{/if}
  </div>
{/if}

{#if dialog === "add"}
  <AddDialog onclose={close} />
{:else if dialog === "settings" || dialog === "sync"}
  <SettingsDialog atSync={dialog === "sync"} onclose={close} />
{:else if dialog}
  <FolderDialog folder={dialog === "editFolder" ? (library.folder ?? null) : null} onclose={close} />
{/if}

<style>
  .columns {
    display: grid;
    grid-template-columns: 244px minmax(0, 1fr) 348px;
    height: 100vh;
  }

  .columns > :global(*) {
    min-height: 0;
  }

  main {
    display: flex;
    flex-direction: column;
  }

  main.arriving {
    border-radius: 16px;
    box-shadow: inset 0 0 0 2px var(--ink);
  }

  header {
    display: flex;
    align-items: center;
    gap: 8px;
    flex: none;
    padding: 18px 24px 14px 12px;
  }

  h1 {
    overflow: hidden;
    font-size: 30px;
    font-weight: 900;
    line-height: 1.3;
    letter-spacing: -0.01em;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  .search {
    display: flex;
    align-items: center;
    gap: 8px;
    /* 狭いときは、題名より先に縮む */
    flex: 1 1 120px;
    min-width: 120px;
    max-width: 280px;
    height: 40px;
    margin-left: auto;
    padding: 0 12px;
    border-radius: 10px;
    color: var(--ink-soft);
    background: var(--well);
  }

  .search:focus-within {
    outline: 2px solid var(--ink);
  }

  .search input {
    flex: 1;
    min-width: 0;
    color: var(--ink);
    outline: none;
    user-select: text;
  }

  .add {
    width: 40px;
    height: 40px;
    margin-left: 4px;
    border-radius: 50%;
    color: var(--on-button);
    background: var(--button);
  }

  .add:hover:not(:disabled) {
    background: var(--button);
    opacity: 0.88;
  }

  .grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(min(196px, 50% - 2px), 1fr));
    align-content: start;
    gap: 10px 4px;
    flex: 1;
    padding: 4px 12px 80px 4px;
    overflow-y: auto;
  }

  .grid.headline {
    grid-template-columns: repeat(auto-fill, minmax(min(340px, 100%), 1fr));
    gap: 2px 4px;
  }

  /* 置く場所は masonry が決める。下の余白の分まで送れるよう、見えない印を置く */
  .grid.natural {
    position: relative;
    display: block;
  }

  .grid.natural::after {
    content: "";
    position: absolute;
    top: var(--end);
    width: 1px;
    height: 70px;
  }

  .grid:focus-visible {
    outline: none;
  }

  .empty {
    margin: auto;
    padding: 24px 40px;
    color: var(--ink-soft);
    text-align: center;
    text-wrap: balance;
    word-break: auto-phrase;
  }

  aside {
    display: flex;
    flex-direction: column;
    overflow: hidden auto;
  }

  aside.filled {
    background: var(--sheet);
  }

  .notice {
    position: fixed;
    bottom: 24px;
    /* 中央の列の真ん中 */
    left: calc((100vw + 244px - 348px) / 2);
    display: flex;
    align-items: center;
    gap: 20px;
    max-width: calc(100vw - 244px - 348px - 32px);
    padding: 12px 20px;
    border-radius: 10px;
    color: var(--on-notice);
    background: var(--notice);
    translate: -50% 0;
  }

  .notice.centered {
    left: 50%;
  }

  .notice button {
    flex: none;
    font-weight: 700;
    color: var(--notice-action);
  }
</style>

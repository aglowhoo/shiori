<script lang="ts">
  import type { Bookmark } from "../lib/api";
  import { folderColor } from "../lib/color";
  import { library } from "../lib/library.svelte";
  import { prefs } from "../lib/prefs.svelte";
  import { headlineOf, siteOf, titleOf } from "../lib/text";
  import Icon from "./Icon.svelte";
  import Ribbon from "./Ribbon.svelte";
  import SiteIcon from "./SiteIcon.svelte";
  import Thumb, { frameRatio } from "./Thumb.svelte";

  let { bookmark }: { bookmark: Bookmark } = $props();

  const selected = $derived(library.selected.has(bookmark.id));
  const folder = $derived(library.tree.find(bookmark.folderId));
  const headline = $derived(prefs.layout === "headline" ? headlineOf(bookmark) : null);
  const tags = $derived(bookmark.tags.map((tag) => `\u2003#${tag}`).join(""));
  /** Tabキーで止まるのは1枚だけ。ほかへは矢印キーで移る */
  const isStop = $derived(
    library.shown.some((b) => b.id === library.current)
      ? library.current === bookmark.id
      : library.shown[0]?.id === bookmark.id,
  );

  function dragstart(event: DragEvent) {
    if (!event.dataTransfer) return;
    // 選んでいないものを動かしたら、それだけを動かす
    if (!selected) library.selectOnly(bookmark.id);
    library.dragging = [...library.selected];
    event.dataTransfer.effectAllowed = "move";
    event.dataTransfer.setData("text/x-shiori", "");

    const ghost = document.createElement("div");
    ghost.className = "drag-ghost";
    ghost.textContent = library.dragging.length > 1 ? `${library.dragging.length}件` : titleOf(bookmark);
    document.body.append(ghost);
    event.dataTransfer.setDragImage(ghost, -10, 18);
    // 絵を写し取ったあとは要らない
    setTimeout(() => ghost.remove());
  }

  function keydown(event: KeyboardEvent) {
    if (event.target !== event.currentTarget || event.key !== " ") return;
    library.click(bookmark.id, event);
    event.preventDefault();
  }

  function contextmenu(event: MouseEvent) {
    event.preventDefault();
    // 選んでいないものの上なら、それだけを選び直す
    if (!selected) library.selectOnly(bookmark.id);
    // キーボードから開いたときは、カードの中に出す
    const { left, top } = (event.currentTarget as Element).getBoundingClientRect();
    const byMouse = event.button === 2;
    library.menu = { x: byMouse ? event.clientX : left + 48, y: byMouse ? event.clientY : top + 48 };
  }
</script>

{#snippet openButton(size: number)}
  <button
    class="open"
    title="ページを開く"
    aria-label="ページを開く"
    tabindex="-1"
    onclick={(e) => {
      e.stopPropagation();
      library.open(bookmark.url);
    }}
    ondblclick={(e) => e.stopPropagation()}
  >
    <Icon name="open" {size} />
  </button>
{/snippet}

{#snippet site(text: string)}
  <div class="site">
    {#if bookmark.hasArticle}<span title="本文を保存済み"><Icon name="read" size={13} /></span>{/if}
    {text}
  </div>
{/snippet}

<div
  class="card {prefs.layout}"
  class:selected
  class:moving={library.dragging.includes(bookmark.id)}
  role="option"
  aria-selected={selected}
  tabindex={isStop ? 0 : -1}
  draggable="true"
  onclick={(e) => library.click(bookmark.id, e)}
  ondblclick={() => library.open(bookmark.url)}
  onkeydown={keydown}
  oncontextmenu={contextmenu}
  ondragstart={dragstart}
  ondragend={() => (library.dragging = [])}
>
  {#if headline}
    <SiteIcon {bookmark} />
    <div class="lines">
      <div class="title">{headline.title}</div>
      {@render site(headline.byline + tags)}
    </div>
    {#if folder}
      <div class="ribbon"><Ribbon color={folderColor(folder.colorIndex)} width={10} length={24} /></div>
    {/if}
    {@render openButton(18)}
  {:else}
    <div class="picture" style:aspect-ratio={prefs.layout === "natural" ? frameRatio(bookmark) : undefined}>
      <div class="cut"><Thumb {bookmark} /></div>
      {#if folder}
        <div class="ribbon"><Ribbon color={folderColor(folder.colorIndex)} width={14} length={34} /></div>
      {/if}
      {@render openButton(17)}
    </div>
    <div class="title">{titleOf(bookmark)}</div>
    {#if prefs.layout === "natural"}
      {#if bookmark.memo.trim()}<div class="memo">{bookmark.memo.trim()}</div>{/if}
      {@render site(siteOf(bookmark) + tags)}
    {:else}
      {@render site(siteOf(bookmark))}
    {/if}
  {/if}
</div>

<style>
  .card {
    padding: 8px 8px 10px;
    border-radius: 12px;
    content-visibility: auto;
    contain-intrinsic-size: auto 210px;
  }

  /* 高さを測って並べるので、画面の外でも省かずに組み立てる */
  .card.natural {
    position: absolute;
    content-visibility: visible;
  }

  .card.headline {
    position: relative;
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 10px 52px 10px 12px;
    contain-intrinsic-size: auto 64px;
  }

  .card.selected {
    background: var(--sheet);
    box-shadow: inset 0 0 0 2px var(--ink);
  }

  .card.moving {
    opacity: 0.45;
  }

  .card:focus-visible {
    outline-offset: -2px;
  }

  .picture {
    position: relative;
    aspect-ratio: 16 / 9;
    overflow: hidden;
    border-radius: 6px;
  }

  .cut {
    height: 100%;
    clip-path: polygon(44px 0, 100% 0, 100% 100%, 0 100%, 0 44px);
  }

  .ribbon {
    position: absolute;
    top: 0;
    right: 12px;
  }

  .headline .ribbon {
    right: 60px;
  }

  .picture .open {
    position: absolute;
    top: 0;
    left: 0;
    width: 44px;
    height: 44px;
    padding: 4px 0 0 4px;
    display: flex;
    clip-path: polygon(0 0, 100% 0, 0 100%);
  }

  .headline .open {
    position: absolute;
    top: calc(50% - 18px);
    right: 10px;
    display: grid;
    place-items: center;
    width: 36px;
    height: 36px;
    border-radius: 50%;
    color: var(--ink-soft);
  }

  .open:hover,
  .open:focus-visible {
    outline: none;
    background: var(--well);
  }

  .lines {
    flex: 1;
    min-width: 0;
  }

  .title {
    display: -webkit-box;
    overflow: hidden;
    margin-top: 9px;
    font-weight: 700;
    line-height: 1.45;
    overflow-wrap: anywhere;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    line-clamp: 2;
  }

  .natural .title {
    -webkit-line-clamp: 3;
    line-clamp: 3;
  }

  .headline .title {
    margin-top: 0;
  }

  .memo {
    display: -webkit-box;
    overflow: hidden;
    margin-top: 3px;
    font-size: 12px;
    line-height: 1.6;
    white-space: pre-line;
    overflow-wrap: anywhere;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 3;
    line-clamp: 3;
  }

  .site {
    overflow: hidden;
    margin-top: 2px;
    font-size: 12px;
    color: var(--ink-soft);
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  .site span {
    margin-right: 2px;
    vertical-align: -2px;
  }

  :global(.drag-ghost) {
    position: fixed;
    top: -200px;
    max-width: 240px;
    padding: 8px 16px;
    overflow: hidden;
    border-radius: 8px;
    font-weight: 700;
    white-space: nowrap;
    text-overflow: ellipsis;
    background: var(--button);
    color: var(--on-button);
  }
</style>

<!-- 保存した本文を読む画面。通信がなくても、元のページがなくなっていても読める -->
<script lang="ts">
  import { onMount, tick } from "svelte";
  import { api, type Bookmark } from "../lib/api";
  import { articles } from "../lib/articles.svelte";
  import { parseArticle, type Block, type Run } from "../lib/blocks";
  import { library } from "../lib/library.svelte";
  import { siteOf, timeAgo, titleOf } from "../lib/text";
  import { watchUnsaved } from "../lib/unsaved";
  import Icon from "./Icon.svelte";
  import SavedPicture from "./SavedPicture.svelte";

  let { bookmark, onclose }: { bookmark: Bookmark; onclose: () => void } = $props();

  // 開いている間は、別のブックマークに替わらない
  // svelte-ignore state_referenced_locally
  const id = bookmark.id;
  let article = $state.raw<{ blocks: Block[]; savedAt: number } | null>(null);
  let message = $state<string | null>(null);
  let read = $state(0);
  let scroller: HTMLElement;
  let parts: HTMLElement[] = [];
  /** 一番上に見えている部品の番号と、そこからのずれ。画面を閉じたあとでは測れないので、動くたびに覚えておく */
  let place = { position: 0, offset: 0 };
  let timer = 0;

  async function load() {
    const saved = await api.article(id);
    // 開いている間に、ほかの端末で消された
    if (!saved) return onclose();
    article = { blocks: parseArticle(saved.html, bookmark.title), savedAt: saved.savedAt };
    await tick();
    parts = [...scroller.querySelectorAll<HTMLElement>("[data-part]")];
    const top = parts[saved.position];
    if (top) scroller.scrollTop = top.offsetTop + saved.offset;
    measure();
  }

  function savePosition() {
    clearTimeout(timer);
    timer = 0;
    return api.setPosition(id, place.position, place.offset);
  }

  function measure() {
    const top = scroller.scrollTop;
    const rest = scroller.scrollHeight - scroller.clientHeight;
    read = rest > 1 ? Math.min(1, top / rest) : 1;
    let position = 0;
    for (let end = parts.length; end - position > 1; ) {
      const middle = (position + end) >> 1;
      if (parts[middle]!.offsetTop <= top) position = middle;
      else end = middle;
    }
    place = { position, offset: Math.round(top - (parts[position]?.offsetTop ?? 0)) };
  }

  function onscroll() {
    measure();
    clearTimeout(timer);
    timer = window.setTimeout(() => savePosition().catch(console.error), 600);
  }

  onMount(() => {
    const before = document.activeElement as HTMLElement | null;
    scroller.focus();
    load().catch((e) => {
      library.notify({ text: `本文を開けませんでした（${e}）` });
      onclose();
    });
    const stop = watchUnsaved(() => (timer ? savePosition() : undefined));
    return () => {
      stop();
      if (timer) savePosition().catch(console.error);
      before?.focus();
    };
  });

  async function refresh() {
    message = null;
    if (timer) await savePosition();
    const failure = await articles.save(bookmark);
    if (!failure) await load();
    message = failure ?? "新しい内容に取り直しました";
  }

  async function remove() {
    onclose();
    await articles.remove(id);
  }

  /** 画面の中でページを開かず、いつものブラウザで開く */
  function openLink(event: MouseEvent) {
    const link = (event.target as Element).closest("a");
    if (!link) return;
    event.preventDefault();
    if (event.button < 2) library.open(link.href);
  }
</script>

<svelte:window
  onkeydown={(e) => {
    if (e.key === "Escape") onclose();
  }}
/>

{#snippet text(runs: Run[])}
  {#each runs as run, i (i)}
    {#if run.link}
      <a href={run.link} title={run.link} draggable="false" class:bold={run.bold} class:italic={run.italic}
        >{#if run.code}<code>{run.text}</code>{:else}{run.text}{/if}</a
      >
    {:else if run.code}
      <code class:bold={run.bold}>{run.text}</code>
    {:else if run.bold || run.italic}
      <span class:bold={run.bold} class:italic={run.italic}>{run.text}</span>
    {:else}{run.text}{/if}
  {/each}
{/snippet}

<div class="reader" role="dialog" aria-modal="true" aria-label={titleOf(bookmark)}>
  <header>
    <button class="icon-button" title="戻る（Esc）" aria-label="戻る" onclick={onclose}><Icon name="back" /></button>
    <button class="icon-button" title="元のページを開く" aria-label="元のページを開く" onclick={() => library.open(bookmark.url)}>
      <Icon name="open" />
    </button>
  </header>
  <!-- どこまで読んだかを示す細い線 -->
  <div class="progress"><div style:scale="{article ? read : 0} 1"></div></div>

  <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
  <div class="scroller" tabindex="-1" bind:this={scroller} {onscroll} onclick={openLink} onauxclick={openLink}>
    <article>
      <div class="title" data-part>
        <h1>{titleOf(bookmark)}</h1>
        <p>
          {siteOf(bookmark)}{#if article}<span>{timeAgo(article.savedAt)}の内容</span>{/if}
        </p>
      </div>
      {#each article?.blocks ?? [] as block, i (i)}
        {#if block.kind === "words"}
          <div
            class="words level{block.level}"
            class:tight={block.tight}
            class:quote={block.quote}
            class:caption={block.caption}
            class:item={block.indent > 0}
            style:margin-left="{18 * Math.max(0, block.indent - 1)}px"
            role={block.level > 0 ? "heading" : undefined}
            aria-level={block.level > 0 ? block.level : undefined}
            data-part
          >
            {#if block.indent > 0}<span class="marker">{block.marker ?? ""}</span>{/if}
            <div class="text">{@render text(block.runs)}</div>
          </div>
        {:else if block.kind === "picture"}
          <div class="picture" data-part><SavedPicture {id} picture={block} version={article!.savedAt} /></div>
        {:else if block.kind === "code"}
          <pre data-part>{block.text}</pre>
        {:else if block.kind === "table"}
          {@const columns = Math.max(...block.rows.map((row) => row.length))}
          <div class="table" data-part>
            <table>
              <tbody>
                {#each block.rows as row, y (y)}
                  <tr>
                    {#each row as cell, x (x)}
                      <td class:bold={y === 0 && block.header} colspan={row.length === 1 ? columns : undefined}>
                        {#each cell as part, i (i)}
                          {#if part.kind === "text"}
                            <div class="lines">{@render text(part.runs)}</div>
                          {:else}
                            <SavedPicture {id} picture={part} version={article!.savedAt} />
                          {/if}
                        {/each}
                      </td>
                    {/each}
                  </tr>
                {/each}
              </tbody>
            </table>
          </div>
        {:else}
          <hr data-part />
        {/if}
      {/each}
      {#if article}
        {@const saving = articles.saving.has(id)}
        <footer data-part>
          <button class="text-button" onclick={() => library.open(bookmark.url)}>元のページを開く</button>
          <button class="text-button" disabled={saving} onclick={refresh}>
            {saving ? "取り直しています" : "本文を取り直す"}
          </button>
          <button class="text-button" disabled={saving} onclick={remove}>保存した本文を消す</button>
          {#if message}<p role="status">{message}</p>{/if}
        </footer>
      {/if}
    </article>
  </div>
</div>

<style>
  .reader {
    position: fixed;
    inset: 0;
    display: flex;
    flex-direction: column;
    background: var(--ground);
  }

  header {
    display: flex;
    justify-content: space-between;
    flex: none;
    padding: 10px 14px;
  }

  .progress {
    flex: none;
    height: 2px;
    background: var(--line);
  }

  .progress div {
    height: 100%;
    background: var(--ink-soft);
    transform-origin: left;
  }

  .scroller {
    position: relative;
    flex: 1;
    overflow-y: auto;
    outline: none;
  }

  article {
    max-width: 680px;
    margin: 0 auto;
    padding: 0 22px 64px;
    font-size: 16px;
    line-height: 30px;
    overflow-wrap: anywhere;
    user-select: text;
    cursor: text;
  }

  .title {
    padding: 26px 0 14px;
  }

  h1 {
    font-size: 24px;
    font-weight: 900;
    line-height: 1.45;
    text-wrap: balance;
    word-break: auto-phrase;
  }

  .title p,
  footer p {
    margin-top: 8px;
    font-size: 12px;
    line-height: 1.6;
    color: var(--ink-soft);
  }

  .title span {
    margin-left: 10px;
  }

  .words {
    display: flex;
    padding: 6px 0;
  }

  .words.item {
    padding: 1px 0;
  }

  .words.level1,
  .words.level2,
  .words.level3,
  .words.level4 {
    padding: 20px 0 2px;
    font-weight: 700;
    text-wrap: balance;
    word-break: auto-phrase;
  }

  .words.level1,
  .words.level2 {
    padding-top: 28px;
    font-size: 20px;
  }

  .words.level3 {
    font-size: 18px;
    line-height: 28px;
  }

  .words.level4 {
    line-height: 24px;
  }

  .words.quote {
    padding-left: 16px;
    border-left: 3px solid var(--ink-faint);
  }

  .words.caption {
    padding-top: 0;
    font-size: 12px;
    line-height: 1.6;
  }

  .words.quote,
  .words.caption,
  .marker {
    color: var(--ink-soft);
  }

  .words.tight {
    padding-top: 0;
    padding-bottom: 0;
  }

  /* 2つ目以降の段落には印が付かないが、文章の左端はそろえる */
  .marker {
    flex: none;
    min-width: 22px;
    padding-right: 6px;
  }

  .text {
    flex: 1;
    min-width: 0;
  }

  .bold {
    font-weight: 700;
  }

  .italic {
    font-style: italic;
  }

  a {
    color: inherit;
    text-decoration: underline 1px;
    text-underline-offset: 4px;
    cursor: pointer;
  }

  a:hover {
    text-decoration-thickness: 2px;
  }

  code,
  pre {
    font-family: Consolas, "Noto Sans Mono CJK JP", "BIZ UDGothic", monospace;
    background: var(--sheet);
  }

  code {
    padding: 2px 4px;
    border-radius: 4px;
    font-size: 0.9em;
  }

  pre {
    margin: 10px 0;
    padding: 12px 14px;
    border-radius: 8px;
    font-size: 13px;
    line-height: 20px;
    overflow-x: auto;
  }

  .picture {
    padding: 12px 0;
  }

  .table {
    padding: 12px 0;
    overflow-x: auto;
  }

  table {
    border-collapse: collapse;
    font-size: 14px;
    line-height: 1.6;
  }

  tr {
    border-bottom: 1px solid var(--line);
  }

  /* 入りきる幅に折り返し、細くなりすぎるなら横に送る */
  td {
    min-width: 6em;
    padding: 8px 18px 9px 0;
    vertical-align: top;
  }

  td :global(img) {
    margin: 4px 0;
  }

  .lines {
    white-space: pre-wrap;
  }

  hr {
    margin: 22px 0;
    border: 0;
    border-top: 1px solid var(--line);
  }

  footer {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    margin-top: 36px;
    padding-top: 8px;
    border-top: 1px solid var(--line);
    font-size: 14px;
    line-height: 1.6;
    user-select: none;
    cursor: default;
  }

  footer p {
    width: 100%;
    margin: 0;
    padding: 0 12px;
  }
</style>

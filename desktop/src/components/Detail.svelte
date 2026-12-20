<!-- 選んだブックマーク1件の詳細 -->
<script lang="ts">
  import { api, type Bookmark } from "../lib/api";
  import { articles, canSave } from "../lib/articles.svelte";
  import { folderColor } from "../lib/color";
  import { library } from "../lib/library.svelte";
  import { normalizeTag, shortUrl, siteOf, timeAgo } from "../lib/text";
  import AutoField from "./AutoField.svelte";
  import FolderSelect from "./FolderSelect.svelte";
  import Icon from "./Icon.svelte";
  import PostLinks from "./PostLinks.svelte";
  import Ribbon from "./Ribbon.svelte";
  import Thumb from "./Thumb.svelte";

  let { bookmark }: { bookmark: Bookmark } = $props();

  // 欄を離れて保存するころには別のブックマークに替わっているので、最初のIDを覚えておく
  // svelte-ignore state_referenced_locally
  const id = bookmark.id;
  const folder = $derived(library.tree.find(bookmark.folderId));
  const choice = $derived(library.choices.get(id));

  let failure = $state<string | null>(null);
  async function saveArticle() {
    failure = null;
    failure = await articles.save(bookmark);
  }

  let tag = $state("");
  const typed = $derived(normalizeTag(tag));
  const suggestions = $derived(
    library.tags.filter((t) => !bookmark.tags.includes(t) && t.toLowerCase().includes(typed.toLowerCase())).slice(0, 8),
  );

  function addTag(name: string) {
    tag = "";
    if (name) library.change(() => api.addTag(id, name));
  }
</script>

<div class="picture">
  <Thumb {bookmark} titleSize={20} />
  {#if folder}
    <div class="ribbon"><Ribbon color={folderColor(folder.colorIndex)} width={22} length={56} /></div>
  {/if}
</div>

<div class="body">
  <AutoField
    value={bookmark.title}
    label="題名"
    placeholder={shortUrl(bookmark.url)}
    oneLine
    onsave={(_, title) => library.change(() => api.setTitle(id, title))}
  />
  <p class="quiet">{siteOf(bookmark)}<span class="saved">{timeAgo(bookmark.createdAt)}に保存</span></p>

  <div class="actions">
    <button class="wide-button" onclick={() => library.open(bookmark.url)}><Icon name="open" size={18} />ページを開く</button>
    <button
      class="icon-button"
      title="ページ情報を取り直す"
      aria-label="ページ情報を取り直す"
      onclick={() => api.refreshMeta(id).catch((e) => library.notify({ text: `取り直せませんでした（${e}）` }))}
    >
      <Icon name="refresh" />
    </button>
    <button class="icon-button" title="削除" aria-label="削除" onclick={() => library.remove([id])}>
      <Icon name="trash" />
    </button>
  </div>
  {#if articles.saving.has(id)}
    <button class="wide-button article" disabled>本文を保存しています</button>
  {:else if bookmark.hasArticle}
    <button class="wide-button article" onclick={() => (articles.reading = id)}><Icon name="read" size={18} />本文を読む</button>
  {:else if canSave(bookmark)}
    <button class="wide-button article" onclick={saveArticle}><Icon name="keep" size={18} />本文を保存</button>
  {/if}
  {#if failure}<p class="quiet" role="alert">{failure}</p>{/if}
  {#if bookmark.sourceUrl}
    {@const source = bookmark.sourceUrl}
    <button class="text-button source" onclick={() => library.open(source)}>元のポストを開く</button>
  {/if}

  {#if choice}<PostLinks {bookmark} {choice} />{/if}

  <h2>メモ</h2>
  <AutoField
    value={bookmark.memo}
    label="メモ"
    placeholder="気になった点や、あとで見返す理由"
    onsave={(before, after) => library.change(() => api.editMemo(id, before, after))}
  />

  <h2>タグ</h2>
  {#if bookmark.tags.length > 0}
    <div class="tags">
      {#each bookmark.tags as name (name)}
        <button class="tag" title="タグを外す" onclick={() => library.change(() => api.removeTag(id, name))}>
          #{name}<Icon name="close" size={12} />
        </button>
      {/each}
    </div>
  {/if}
  <input
    class="field"
    aria-label="タグを追加"
    placeholder="タグを追加"
    bind:value={tag}
    onkeydown={(e) => {
      if (e.key === "Enter" && !e.isComposing) addTag(typed);
    }}
  />
  {#if suggestions.length > 0}
    <div class="suggestions">
      {#each suggestions as name (name)}
        <button onclick={() => addTag(name)}>#{name}</button>
      {/each}
    </div>
  {/if}

  <h2>フォルダ</h2>
  <FolderSelect value={bookmark.folderId} label="フォルダ" none="未整理" onselect={(to) => library.move([id], to)} />

  {#if bookmark.description.trim()}
    <h2>ページの説明</h2>
    <p class="description">{bookmark.description}</p>
  {/if}
</div>

<style>
  .picture {
    position: relative;
    aspect-ratio: 16 / 9;
  }

  .ribbon {
    position: absolute;
    top: 0;
    right: 22px;
  }

  .body {
    padding: 14px 22px 32px;
  }

  h2 {
    margin: 24px 0 8px;
    font-size: 14px;
    font-weight: 700;
  }

  .quiet {
    margin-top: 2px;
    font-size: 12px;
    color: var(--ink-soft);
  }

  .saved {
    margin-left: 10px;
  }

  .actions {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 16px;
  }

  .actions .wide-button {
    flex: 1;
  }

  .article {
    width: 100%;
    margin-top: 8px;
    color: var(--ink);
    background: var(--well);
  }

  .article:disabled {
    color: var(--ink-soft);
  }

  .source {
    margin: 6px 0 0 -12px;
    color: var(--ink-soft);
  }

  .tags {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    margin-bottom: 8px;
  }

  .tag {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    max-width: 100%;
    padding: 4px 9px 4px 12px;
    border-radius: 99px;
    font-size: 13px;
    font-weight: 700;
    overflow-wrap: anywhere;
    text-align: left;
    background: var(--well);
  }

  .suggestions {
    display: flex;
    flex-wrap: wrap;
    margin-top: 4px;
  }

  .suggestions button {
    padding: 4px 8px;
    border-radius: 8px;
    font-size: 13px;
    color: var(--ink-soft);
  }

  .tag:hover,
  .suggestions button:hover {
    color: var(--ink);
    background: var(--line);
  }

  .description {
    font-size: 13px;
    line-height: 1.7;
    color: var(--ink-soft);
    overflow-wrap: anywhere;
    user-select: text;
    cursor: text;
  }
</style>

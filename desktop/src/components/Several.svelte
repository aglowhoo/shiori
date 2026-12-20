<!-- 2件以上を選んでいるときに、まとめてできること -->
<script lang="ts">
  import { articles, canSave } from "../lib/articles.svelte";
  import { library } from "../lib/library.svelte";
  import { titleOf } from "../lib/text";
  import FolderSelect from "./FolderSelect.svelte";
  import Icon from "./Icon.svelte";

  const ids = $derived(library.chosen.map((b) => b.id));
  const saving = $derived(ids.some((id) => articles.saving.has(id)));
</script>

<div class="body">
  <div class="head">
    <h2>{ids.length}件を選択中</h2>
    <button class="icon-button" title="選択をやめる" aria-label="選択をやめる" onclick={() => library.clearSelection()}>
      <Icon name="close" />
    </button>
  </div>
  <ul>
    {#each library.chosen as bookmark (bookmark.id)}
      <li>{titleOf(bookmark)}</li>
    {/each}
  </ul>
  <p>左の栞へドラッグしても移せます。</p>
  <FolderSelect
    value={null}
    label="移す先"
    none="未整理"
    prompt="フォルダへ移す"
    onselect={(to) => library.move(ids, to)}
  />
  {#if library.chosen.some((b) => canSave(b) && !b.hasArticle)}
    <button class="text-button" disabled={saving} onclick={() => articles.saveAll(library.chosen.filter((b) => !b.hasArticle))}>
      <Icon name="keep" size={18} />{saving ? "本文を保存しています" : "本文を保存"}
    </button>
  {/if}
  <button class="text-button" onclick={() => library.remove(ids)}><Icon name="trash" size={18} />{ids.length}件を削除</button>
</div>

<style>
  .body {
    display: flex;
    flex-direction: column;
    gap: 14px;
    max-height: 100%;
    padding: 24px 22px;
  }

  .head {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  h2 {
    font-size: 19px;
  }

  ul {
    flex: 0 1 auto;
    min-height: 48px;
    margin: 0;
    padding: 0;
    overflow-y: auto;
    list-style: none;
  }

  li {
    padding: 5px 0;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  p {
    font-size: 12px;
    color: var(--ink-soft);
  }

  .text-button {
    display: flex;
    align-items: center;
    align-self: start;
    gap: 8px;
    margin-left: -12px;
  }
</style>

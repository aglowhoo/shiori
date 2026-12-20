<!-- ポストの中にURLが2つ以上あるとき、最初のもの以外も追加できるようにする -->
<script lang="ts">
  import type { Bookmark } from "../lib/api";
  import { library, type Choice } from "../lib/library.svelte";
  import { shortUrl } from "../lib/text";

  let { bookmark, choice }: { bookmark: Bookmark; choice: Choice } = $props();

  const isSaved = (url: string) => choice.saved.has(url) || library.bookmarks.some((b) => b.url === url);
</script>

<h2>ポスト内のURL</h2>
<ul>
  {#each choice.links as link (link.url)}
    <li>
      <span title={link.url}>{shortUrl(link.url)}</span>
      {#if isSaved(link.url)}
        <small>保存済み</small>
      {:else}
        <button class="text-button" onclick={() => library.addLink(choice, link, bookmark.folderId)}>追加</button>
      {/if}
    </li>
  {/each}
</ul>

<style>
  h2 {
    margin: 24px 0 4px;
    font-size: 14px;
    font-weight: 700;
  }

  ul {
    margin: 0;
    padding: 0;
    list-style: none;
  }

  li {
    display: flex;
    align-items: center;
    gap: 8px;
    min-height: 36px;
  }

  span {
    flex: 1;
    overflow: hidden;
    font-size: 13px;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  small {
    font-size: 12px;
    color: var(--ink-soft);
  }

  .text-button {
    flex: none;
    margin-right: -12px;
  }
</style>

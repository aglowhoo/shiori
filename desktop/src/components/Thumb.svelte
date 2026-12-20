<!-- ページの画像。画像がないか読み込めなければ、サイトの色の地に題名を置いた表紙を描く -->
<script module lang="ts">
  import { SvelteMap, SvelteSet } from "svelte/reactivity";
  import { api, type Bookmark } from "../lib/api";

  /** 読み込めなかった画像。カードで分かっていれば、詳細でもすぐに表紙を出す */
  const broken = new SvelteSet<string>();
  /** 読み込んで分かった、画像の横÷縦 */
  const ratios = new SvelteMap<string, number>();

  /** 枠の縦横比。極端に細長い画像は途中で切る */
  export function frameRatio({ imageUrl, imageRatio }: Bookmark): number {
    if (!imageUrl || broken.has(imageUrl)) return 1.6;
    return Math.min(1.95, Math.max(0.8, imageRatio ?? ratios.get(imageUrl) ?? 1.7));
  }

  function remember(bookmark: Bookmark, url: string, { naturalWidth: w, naturalHeight: h }: HTMLImageElement) {
    if (bookmark.imageRatio !== null || ratios.has(url) || !w || !h) return;
    ratios.set(url, w / h);
    api.setImageRatio(bookmark.id, url, w / h).catch(console.error);
  }
</script>

<script lang="ts">
  import { coverColor } from "../lib/color";
  import { hostOf, siteOf } from "../lib/text";

  let { bookmark, titleSize = 15 }: { bookmark: Bookmark; titleSize?: number } = $props();
</script>

{#if bookmark.imageUrl && !broken.has(bookmark.imageUrl)}
  {@const url = bookmark.imageUrl}
  <img
    class="image"
    src={url}
    alt=""
    loading="lazy"
    draggable="false"
    onload={(e) => remember(bookmark, url, e.currentTarget as HTMLImageElement)}
    onerror={() => broken.add(url)}
  />
{:else}
  <div class="cover" style:background-color={coverColor(bookmark)} style:--title-size="{titleSize}px">
    <div class="title">{bookmark.title.trim() || siteOf(bookmark)}</div>
    <div class="site">
      {#if bookmark.iconUrl && !broken.has(bookmark.iconUrl)}
        {@const url = bookmark.iconUrl}
        <img src={url} alt="" width="14" height="14" draggable="false" onerror={() => broken.add(url)} />
      {/if}
      <span>{hostOf(bookmark.url)}</span>
    </div>
  </div>
{/if}

<style>
  .image {
    display: block;
    width: 100%;
    height: 100%;
    object-fit: cover;
    background: var(--well);
  }

  .cover {
    display: flex;
    flex-direction: column;
    justify-content: flex-end;
    height: 100%;
    padding: 10px 12px;
    color: #fff;
    /* 右下の角だけ明るくして、左上の切り落としと向かい合わせにする */
    background-image: linear-gradient(to top left, rgb(255 255 255 / 0.09) 50%, transparent 50%);
    background-size: 64px 64px;
    background-position: right bottom;
    background-repeat: no-repeat;
  }

  .title {
    display: -webkit-box;
    overflow: hidden;
    font-size: var(--title-size);
    font-weight: 700;
    line-height: 1.45;
    overflow-wrap: anywhere;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    line-clamp: 2;
  }

  .site {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 3px;
    font-size: 11px;
    color: rgb(255 255 255 / 0.8);
  }

  .site img {
    border-radius: 3px;
  }

  .site span {
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
</style>

<!-- ページのアイコン。白い地に置いて、暗い色のアイコンも見えるようにする。なければサイトの色の地に頭文字 -->
<script lang="ts">
  import type { Bookmark } from "../lib/api";
  import { coverColor } from "../lib/color";
  import { siteOf } from "../lib/text";

  let { bookmark }: { bookmark: Bookmark } = $props();

  let broken = $state<string | null>(null);
</script>

{#if bookmark.iconUrl && bookmark.iconUrl !== broken}
  <div class="icon"><img src={bookmark.iconUrl} alt="" loading="lazy" draggable="false" onerror={() => (broken = bookmark.iconUrl)} /></div>
{:else}
  <div class="icon letter" style:background={coverColor(bookmark)}>{[...siteOf(bookmark)][0]?.toUpperCase()}</div>
{/if}

<style>
  .icon {
    display: grid;
    flex: none;
    place-items: center;
    width: 34px;
    height: 34px;
    border-radius: 9px;
    background: #fff;
  }

  .letter {
    font-weight: 700;
    color: #fff;
  }

  img {
    width: 20px;
    height: 20px;
    border-radius: 4px;
    object-fit: contain;
  }
</style>

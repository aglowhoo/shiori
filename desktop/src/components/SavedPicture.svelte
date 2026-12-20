<!-- 本文の画像。保存できていなければ、つながっているときに限って元の場所から読む -->
<script lang="ts">
  import type { Picture } from "../lib/blocks";

  let { id, picture, version }: { id: string; picture: Picture; version: number } = $props();

  let failures = $state(0);
  // 取り直すと、同じURLの画像が変わることがあるので、保存した時刻も付ける
  const saved = $derived(`http://picture.localhost/${id}?url=${encodeURIComponent(picture.url)}&v=${version}`);
</script>

{#if failures < 2}
  <img
    src={failures === 0 ? saved : picture.url}
    alt={picture.alt}
    width={picture.width}
    height={picture.height}
    loading="lazy"
    draggable="false"
    onerror={() => failures++}
  />
{/if}

<style>
  img {
    display: block;
    max-width: 100%;
    height: auto;
    margin: 0 auto;
    border-radius: 6px;
  }
</style>

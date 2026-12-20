<!--
  棚の栞。スマホの栞を横に倒したもので、左の端から右へ突き出す。
  右の角を落とし、穴を開けてある。選んでいる栞は少し引き出され、穴に赤い紐が通る
-->
<script lang="ts">
  import { contentOn } from "../lib/color";
  import { library } from "../lib/library.svelte";
  import { mayHaveUrls, urlsIn } from "../lib/transfer";

  interface Props {
    label: string;
    count: number;
    active: boolean;
    /** フォルダの色。なければ紙の色 */
    color?: string;
    depth?: number;
    onselect: () => void;
    /** ここへブックマークを落としたとき。なければ落とせない */
    ondropped?: (ids: string[]) => void;
    /** ブラウザなどからURLを落としたときの入れ先 */
    folderId?: string | null;
  }
  let { label, count, active, color, depth = 0, onselect, ondropped, folderId = null }: Props = $props();

  let over = $state(false);
  const accepts = (event: DragEvent) =>
    library.dragging.length > 0 ? ondropped !== undefined : mayHaveUrls(event.dataTransfer);

  function drop(event: DragEvent) {
    over = false;
    if (!accepts(event)) return;
    event.preventDefault();
    if (library.dragging.length > 0) ondropped?.(library.dragging);
    else void library.addUrls(urlsIn(event.dataTransfer), folderId);
  }
</script>

<div class="slip" class:active class:over style:--depth={depth}>
  <button
    class="paper"
    style:background={color ?? "var(--sheet)"}
    style:color={color ? contentOn(color) : "var(--ink)"}
    aria-current={active ? "page" : undefined}
    onclick={onselect}
    ondragover={(e) => {
      if (!accepts(e)) return;
      e.preventDefault();
      over = true;
    }}
    ondragleave={() => (over = false)}
    ondrop={drop}
  >
    <span class="label">{label}</span>
    <span class="count">{count}</span>
  </button>
  <svg class="cord" viewBox="-10 -10 50 20" width="50" height="20" aria-hidden="true">
    <!-- 形はアプリのアイコンと同じ。上向きに描いて、右へ倒す -->
    <g transform="rotate(90)">
      <path fill="var(--cord-shade)" d="M-2,-14.7 L2,-14.7 L-3.6,-32.7 L-7.6,-31.3 Z" />
      <path fill="var(--cord)" stroke="var(--ground)" stroke-width="2" paint-order="stroke" d="M-2,-14.7 L2,-14.7 L6.4,-28.8 L2.4,-30.2 Z" />
      <path fill="var(--cord)" d="M-2,0.6 H2 V-9 H-2 Z" />
      <rect fill="var(--cord)" x="-3.1" y="-13.7" width="6.2" height="4.8" rx="1.1" />
    </g>
  </svg>
</div>

<style>
  .slip {
    position: relative;
    height: 40px;
    margin-left: calc(var(--depth) * 18px);
    /* 紐の端が出る分を空けておく */
    margin-right: 40px;
    transition: margin-right 0.28s var(--spring);
  }

  .slip.active,
  .slip.over {
    margin-right: 26px;
  }

  .paper {
    display: flex;
    align-items: center;
    gap: 8px;
    width: 100%;
    height: 100%;
    padding: 0 26px 0 20px;
    font-weight: 700;
    text-align: left;
    clip-path: polygon(0 0, calc(100% - 11px) 0, 100% 11px, 100% calc(100% - 11px), calc(100% - 11px) 100%, 0 100%);
    mask: radial-gradient(circle at calc(100% - 10.5px) 50%, transparent 3.4px, #000 3.9px);
  }

  .paper:hover {
    filter: brightness(1.06);
  }

  .over .paper {
    filter: brightness(1.14);
  }

  .paper:focus-visible {
    outline: none;
    box-shadow: inset 0 0 0 2px currentColor;
  }

  .label {
    flex: 1;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  .count {
    font-size: 12px;
    font-weight: 500;
    font-variant-numeric: tabular-nums;
  }

  .cord {
    position: absolute;
    top: 10px;
    /* 紐の原点（左から10px）を、栞の穴に合わせる */
    right: -29.5px;
    pointer-events: none;
    transform: scale(0);
    transform-origin: 10px 50%;
    transition: transform 0.16s ease-in;
  }

  .active .cord {
    transform: scale(1);
    transition: transform 0.42s var(--spring) 0.06s;
  }
</style>

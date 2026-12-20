<!-- 書くと自動で保存される欄。書くのを止めたとき、欄を離れたとき、ウィンドウを閉じるときに保存する -->
<script lang="ts">
  import { onDestroy, untrack } from "svelte";
  import { watchUnsaved } from "../lib/unsaved";

  interface Props {
    value: string;
    label: string;
    placeholder: string;
    oneLine?: boolean;
    /** @param before 書き換える前の内容として、この欄が知っていたもの */
    onsave: (before: string, after: string) => Promise<unknown>;
  }
  let { value, label, placeholder, oneLine = false, onsave }: Props = $props();

  let text = $state(untrack(() => value));
  let saved = untrack(() => value);
  let focused = $state(false);
  let timer = 0;

  function save() {
    clearTimeout(timer);
    if (text === saved) return;
    const before = saved;
    saved = text;
    return onsave(before, text);
  }

  // 書いている最中でなければ、ほかのところで変わった内容を映す
  $effect(() => {
    const latest = value;
    if (!focused && untrack(() => text) === saved) {
      text = latest;
      saved = latest;
    }
  });

  const unwatch = watchUnsaved(save);
  onDestroy(() => {
    unwatch();
    save();
  });
</script>

<textarea
  class={oneLine ? "title" : "field memo"}
  rows="1"
  aria-label={label}
  {placeholder}
  bind:value={text}
  oninput={() => {
    if (oneLine) text = text.replace(/\s*\n\s*/g, " ");
    clearTimeout(timer);
    timer = window.setTimeout(save, 400);
  }}
  onkeydown={(e) => {
    if (oneLine && e.key === "Enter" && !e.isComposing) e.currentTarget.blur();
  }}
  onfocus={() => (focused = true)}
  onblur={() => {
    focused = false;
    save();
  }}
></textarea>

<style>
  textarea {
    display: block;
    width: 100%;
    resize: none;
    field-sizing: content;
    user-select: text;
    cursor: text;
  }

  .title {
    margin: 0 -8px;
    width: calc(100% + 16px);
    padding: 4px 8px;
    border-radius: 8px;
    font-size: 19px;
    font-weight: 700;
    line-height: 1.5;
    /* 説明まで入った長い題名で、下のメモを押し出さない */
    max-height: calc(5lh + 8px);
  }

  .title:hover {
    background: var(--well);
  }

  .memo {
    min-height: 92px;
    line-height: 1.7;
  }
</style>

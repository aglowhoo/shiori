<script lang="ts">
  import { library } from "../lib/library.svelte";

  interface Props {
    value: string | null;
    label: string;
    /** 入れ先がないとき（未整理、いちばん外側）の名前 */
    none: string;
    /** 選べない入れ先を除く */
    allows?: (id: string) => boolean;
    /** まだ選んでいないときに出す文 */
    prompt?: string;
    onselect: (id: string | null) => void;
  }
  let { value, label, none, allows = () => true, prompt, onselect }: Props = $props();
</script>

<select
  class="field"
  aria-label={label}
  value={prompt ? "prompt" : (value ?? "")}
  onchange={(e) => onselect(e.currentTarget.value || null)}
>
  {#if prompt}<option value="prompt" disabled hidden>{prompt}</option>{/if}
  <option value="">{none}</option>
  {#each library.tree.branches.filter((b) => allows(b.folder.id)) as { folder, depth } (folder.id)}
    <option value={folder.id}>{"\u3000".repeat(depth)}{folder.name}</option>
  {/each}
</select>

<style>
  select {
    font: inherit;
    color: inherit;
    border: 0;
  }

  option {
    background: var(--sheet);
    color: var(--ink);
  }
</style>

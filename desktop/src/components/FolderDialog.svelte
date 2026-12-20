<!-- フォルダを作る、または直す -->
<script lang="ts">
  import { api, type Folder } from "../lib/api";
  import { FOLDER_COLORS } from "../lib/color";
  import { library, UNSORTED } from "../lib/library.svelte";
  import FolderSelect from "./FolderSelect.svelte";
  import Modal from "./Modal.svelte";

  /** 直すフォルダ。新しく作るなら null */
  let { folder, onclose }: { folder: Folder | null; onclose: () => void } = $props();

  // 開いたときの内容から始める
  // svelte-ignore state_referenced_locally
  const target = folder;
  const tree = library.tree;
  const here = library.folder?.id ?? null;

  let name = $state(target?.name ?? "");
  let color = $state(target?.colorIndex ?? tree.folders.length % FOLDER_COLORS.length);
  let parentId = $state(target ? target.parentId : tree.canPlace(null, here) ? here : null);
  let confirming = $state(false);

  async function submit(event: SubmitEvent) {
    event.preventDefault();
    if (target) await library.change(() => api.updateFolder(target.id, name, color, parentId));
    else {
      const id = await library.change(() => api.createFolder(name, color, parentId));
      if (id) library.goTo(id);
    }
    onclose();
  }
</script>

{#if target && confirming}
  <Modal title="{target.name}を削除しますか？" {onclose}>
    <p>中身は消えず、{library.nameOf(target.parentId ?? UNSORTED)}に戻ります。</p>
    <div class="actions">
      <button class="text-button" onclick={() => (confirming = false)}>キャンセル</button>
      <button
        class="wide-button"
        onclick={async () => {
          await library.deleteFolder(target);
          onclose();
        }}>フォルダを削除</button
      >
    </div>
  </Modal>
{:else}
  <Modal title={target ? "フォルダを編集" : "新しいフォルダ"} {onclose}>
    <form onsubmit={submit}>
      <!-- svelte-ignore a11y_autofocus -->
      <input class="field" aria-label="名前" placeholder="名前" maxlength="40" autofocus bind:value={name} />

      <div class="colors" role="radiogroup" aria-label="色">
        {#each FOLDER_COLORS as { name: colorName, value }, i (value)}
          <label title={colorName} style:--color={value}>
            <input type="radio" name="color" value={i} aria-label={colorName} bind:group={color} />
          </label>
        {/each}
      </div>

      <FolderSelect
        value={parentId}
        label="入れる場所"
        none="いちばん外側"
        allows={(id) => tree.canPlace(target?.id ?? null, id)}
        onselect={(id) => (parentId = id)}
      />

      <div class="actions">
        {#if target}
          <button type="button" class="text-button delete" onclick={() => (confirming = true)}>削除</button>
        {/if}
        <button type="button" class="text-button" onclick={onclose}>キャンセル</button>
        <button class="wide-button" disabled={!name.trim()}>{target ? "保存" : "作る"}</button>
      </div>
    </form>
  </Modal>
{/if}

<style>
  .colors {
    display: flex;
    justify-content: space-between;
    margin: 20px 0 22px;
  }

  /* 色の見本も、上の角を落とした栞の形にする */
  label {
    width: 34px;
    height: 46px;
    background: var(--color);
    clip-path: polygon(8px 0, calc(100% - 8px) 0, 100% 8px, 100% 100%, 0 100%, 0 8px);
    mask: radial-gradient(circle at 50% 10px, transparent 3px, #000 3.5px);
    transition: translate 0.25s var(--spring);
  }

  label:hover {
    translate: 0 -3px;
  }

  label:has(:checked) {
    translate: 0 -9px;
  }

  label:has(:focus-visible) {
    box-shadow: inset 0 0 0 3px var(--ink);
  }

  label input {
    appearance: none;
  }

  .actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
    margin-top: 24px;
  }

  .delete {
    margin-right: auto;
    margin-left: -12px;
    color: var(--error);
  }
</style>

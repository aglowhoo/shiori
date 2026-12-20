<script lang="ts">
  import { folderColor } from "../lib/color";
  import { ALL, library, UNSORTED } from "../lib/library.svelte";
  import { sync } from "../lib/sync.svelte";
  import Icon from "./Icon.svelte";
  import Slip from "./Slip.svelte";

  let { onnewfolder, onsettings }: { onnewfolder: () => void; onsettings: (atSync: boolean) => void } = $props();
</script>

<div class="shelf">
  <nav aria-label="フォルダ">
    <Slip label="すべて" count={library.countIn(ALL)} active={library.place === ALL} onselect={() => library.goTo(ALL)} />
    <Slip
      label="未整理"
      count={library.countIn(UNSORTED)}
      active={library.place === UNSORTED}
      onselect={() => library.goTo(UNSORTED)}
      ondropped={(ids) => library.move(ids, null)}
    />
    <div class="gap"></div>
    {#each library.tree.branches as { folder, depth } (folder.id)}
      <Slip
        label={folder.name}
        count={library.countIn(folder.id)}
        active={library.place === folder.id}
        color={folderColor(folder.colorIndex)}
        {depth}
        onselect={() => library.goTo(folder.id)}
        ondropped={(ids) => library.move(ids, folder.id)}
        folderId={folder.id}
      />
    {/each}
    <button class="text-button new" onclick={onnewfolder}><Icon name="plus" size={16} />新しいフォルダ</button>
  </nav>
  <div class="foot">
    <button class="icon-button" title="設定" aria-label="設定" onclick={() => onsettings(false)}><Icon name="settings" /></button>
    <button class="text-button sync" class:failed={sync.state.status === "failed"} onclick={() => onsettings(true)}>
      {sync.summary}
    </button>
  </div>
</div>

<style>
  .shelf {
    display: flex;
    flex-direction: column;
  }

  nav {
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
    gap: 5px;
    padding: 24px 0;
    overflow: hidden auto;
    scrollbar-width: none;
  }

  nav > :global(*) {
    flex: none;
  }

  .gap {
    height: 9px;
  }

  .new {
    display: flex;
    align-items: center;
    align-self: start;
    gap: 6px;
    margin: 9px 0 0 8px;
    color: var(--ink-soft);
  }

  .foot {
    display: flex;
    align-items: center;
    gap: 2px;
    padding: 8px 12px 14px 10px;
    color: var(--ink-soft);
  }

  .sync {
    padding: 0 8px;
    font-size: 13px;
    color: var(--ink-soft);
  }

  .sync.failed {
    color: var(--error);
  }
</style>

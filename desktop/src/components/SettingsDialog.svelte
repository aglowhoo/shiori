<script lang="ts">
  import { folderColor } from "../lib/color";
  import { prefs, type Layout, type Theme } from "../lib/prefs.svelte";
  import Modal from "./Modal.svelte";
  import SyncSection from "./SyncSection.svelte";

  /** @property atSync 同期のところまで送って開く */
  let { atSync = false, onclose }: { atSync?: boolean; onclose: () => void } = $props();

  const layouts: Record<Layout, { name: string; about: string }> = {
    natural: { name: "画像に合わせる", about: "画像を元の縦横比に近い形で見せます。メモも一覧に表示します。" },
    uniform: { name: "同じ形にそろえる", about: "画像を横長の長方形にそろえ、題名を2行までにします。メモは右の詳細で読めます。" },
    headline: {
      name: "ヘッドライン",
      about: "画像を出さず、アイコンと題名を並べます。Xのポストは本文を題名にします。",
    },
  };
  const themes: Record<Theme, { name: string; schemes: ("light" | "dark")[] }> = {
    system: { name: "Windowsに合わせる", schemes: ["light", "dark"] },
    light: { name: "ライト", schemes: ["light"] },
    dark: { name: "ダーク", schemes: ["dark"] },
  };
  /** 見本の列ごとの、画像の縦横比 */
  const columns = { natural: [[1.15, 1.95], [1.95, 1.15]], uniform: [[1.78, 1.78], [1.78, 1.78]] };

  const reveal = (section: HTMLElement) => {
    // 窓が開いて、最初のボタンに移ったあとで送る
    if (atSync) requestAnimationFrame(() => section.scrollIntoView({ block: "end" }));
  };

  /** ライセンスの文。大きいので、開いたときに読む（tools/desktop-licenses.py で作る） */
  let licenses = $state<string | null>(null);
  const showLicenses = async () => {
    licenses = (await import("../licenses.txt?raw")).default;
  };
</script>

<Modal title="設定" width={600} closable {onclose}>
  <h3 id="layout">一覧の並べ方</h3>
  <div class="options" role="radiogroup" aria-labelledby="layout">
    {#each Object.entries(layouts) as [value, { name }] (value)}
      <label>
        <input type="radio" name="layout" {value} bind:group={prefs.layout} />
        <span class="sample">
          {#if value === "headline"}
            <span class="column">
              {#each [95, 80, 95, 70] as width, i (i)}
                <span class="headline"><i class="icon"></i><span><i class="line" style:width="{width}%"></i><i class="line thin"></i></span></span>
              {/each}
            </span>
          {:else}
            {#each columns[value as "natural" | "uniform"] as ratios, x (x)}
              <span class="column">
                {#each ratios as ratio, y (y)}
                  <i class="image" style:aspect-ratio={ratio}></i><i class="line short"></i>
                {/each}
              </span>
            {/each}
          {/if}
        </span>
        {name}
      </label>
    {/each}
  </div>
  <p class="about">{layouts[prefs.layout].about}</p>

  <h3 id="theme">配色</h3>
  <div class="options" role="radiogroup" aria-labelledby="theme">
    {#each Object.entries(themes) as [value, { name, schemes }] (value)}
      <label>
        <input type="radio" name="theme" {value} bind:group={prefs.theme} />
        <span class="themes">
          {#each schemes as scheme (scheme)}
            <span class="theme" style:color-scheme={scheme}>
              <i class="words"></i><i class="sheet"></i>
              <span class="slips">
                <i></i><i style:background={folderColor(1)}></i><i style:background={folderColor(3)}></i>
              </span>
            </span>
          {/each}
        </span>
        {name}
      </label>
    {/each}
  </div>

  <section {@attach reveal}>
    <h3>同期</h3>
    <SyncSection />
  </section>

  <section>
    <h3>ライセンス</h3>
    {#if licenses === null}
      <button class="row" onclick={showLicenses}>使っているライブラリのライセンスを表示します</button>
    {:else}
      <pre class="licenses" tabindex="-1" {@attach (pre) => pre.focus()}>{licenses}</pre>
    {/if}
  </section>
</Modal>

<style>
  h3 {
    margin: 0 0 10px;
    font-size: 15px;
  }

  #theme {
    margin-top: 28px;
  }

  section {
    margin-top: 28px;
  }

  .options {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 10px;
  }

  label {
    position: relative;
    padding: 10px;
    border: 2px solid transparent;
    border-radius: 12px;
    font-size: 13px;
    font-weight: 700;
    text-align: center;
    background: var(--ground);
  }

  label:hover {
    border-color: var(--line);
  }

  label:has(:checked) {
    border-color: var(--ink);
  }

  label:has(:focus-visible) {
    outline: 2px solid var(--ink);
    outline-offset: 2px;
  }

  input {
    position: absolute;
    inset: 0;
    opacity: 0;
  }

  i {
    display: block;
  }

  .sample,
  .themes {
    display: flex;
    height: 92px;
    margin-bottom: 8px;
    overflow: hidden;
    border-radius: 4px;
  }

  .sample {
    gap: 8px;
  }

  .column {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 5px;
  }

  .image {
    border-radius: 3px;
    background: var(--ink-faint);
  }

  .line {
    height: 4px;
    border-radius: 2px;
    background: var(--ink-faint);
  }

  .line.short {
    width: 75%;
    margin-bottom: 4px;
    background: var(--line);
  }

  .line.thin {
    width: 50%;
    height: 3px;
    margin-top: 4px;
    background: var(--line);
  }

  .headline {
    display: flex;
    align-items: center;
    gap: 7px;
    height: 19px;
  }

  .headline > span {
    flex: 1;
  }

  .icon {
    width: 14px;
    height: 14px;
    border-radius: 3px;
    background: var(--ink-faint);
  }

  .themes {
    border: 1px solid var(--line);
    border-radius: 6px;
  }

  .theme {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 7px;
    padding: 12px 8px 0;
    background: var(--ground);
  }

  .words {
    width: 70%;
    height: 5px;
    border-radius: 2px;
    background: var(--ink);
  }

  .sheet {
    height: 24px;
    border-radius: 3px;
    background: var(--sheet);
  }

  .slips {
    display: flex;
    gap: 3px;
    margin-top: auto;
  }

  .slips i {
    flex: 1;
    height: 16px;
    clip-path: polygon(0 0, calc(100% - 4px) 0, 100% 4px, 100% 100%, 0 100%);
    background: var(--sheet);
  }

  .row {
    width: 100%;
    padding: 14px 16px;
    border: 0;
    border-radius: 12px;
    font: inherit;
    font-size: 13px;
    color: var(--ink);
    text-align: left;
    background: var(--ground);
  }

  .row:hover {
    outline: 2px solid var(--line);
  }

  .licenses {
    max-height: 360px;
    margin: 0;
    padding: 14px 16px;
    overflow: auto;
    border-radius: 12px;
    font-family: inherit;
    font-size: 11px;
    line-height: 1.5;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    color: var(--ink-soft);
    background: var(--ground);
    user-select: text;
  }

  .about {
    margin-top: 10px;
    font-size: 13px;
    color: var(--ink-soft);
  }
</style>

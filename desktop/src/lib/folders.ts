import type { Folder } from "./api";

/** フォルダを重ねられる深さ。スマホ版（FolderTree.kt）と同じ */
const MAX_DEPTH = 3;

export interface Branch {
  folder: Folder;
  depth: number;
}

/** フォルダの親子関係をたどる。いちばん外側の親は null */
export class FolderTree {
  readonly #byId: Map<string, Folder>;

  constructor(readonly folders: Folder[]) {
    this.#byId = new Map(folders.map((f) => [f.id, f]));
  }

  find(id: string | null): Folder | undefined {
    return id === null ? undefined : this.#byId.get(id);
  }

  childrenOf(id: string | null): Folder[] {
    return this.folders.filter((f) => f.parentId === id);
  }

  /** いちばん外側のフォルダから [id] のフォルダまで */
  pathTo(id: string | null): Folder[] {
    const path: Folder[] = [];
    for (let f = this.find(id); f && !path.includes(f); f = this.find(f.parentId)) path.unshift(f);
    return path;
  }

  /** 親のすぐ下に子が来る順に並べたもの */
  get branches(): Branch[] {
    const walk = (parent: string | null, depth: number): Branch[] =>
      this.childrenOf(parent).flatMap((folder) => [{ folder, depth }, ...walk(folder.id, depth + 1)]);
    return walk(null, 0);
  }

  /** [id] のフォルダ（新しく作るなら null）を [parent] の中に置けるか。自分の中には置けず、深さの上限も超えられない */
  canPlace(id: string | null, parent: string | null): boolean {
    const path = this.pathTo(parent);
    const height = id === null ? 1 : this.#heightOf(id);
    return path.every((f) => f.id !== id) && path.length + height <= MAX_DEPTH;
  }

  #heightOf(id: string): number {
    return 1 + Math.max(0, ...this.childrenOf(id).map((f) => this.#heightOf(f.id)));
  }
}

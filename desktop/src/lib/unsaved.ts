/** 入力欄ごとの、まだ保存していない内容を保存する処理 */
const fields = new Set<() => Promise<unknown> | undefined>();

export function watchUnsaved(save: () => Promise<unknown> | undefined): () => void {
  fields.add(save);
  return () => fields.delete(save);
}

/** ウィンドウを閉じる前に呼ぶ */
export const saveAll = () => Promise.all([...fields].map((save) => save()));

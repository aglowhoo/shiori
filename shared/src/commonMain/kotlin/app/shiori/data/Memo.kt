package app.shiori.data

// メモには、自分で書いた文と自動で入る文（ツイートの本文など）が同居する。
// 書いている最中に自動の文が届いても、どちらも消えないようにする。

private const val GAP = "\n\n"

/** 自動の文を、自分で書いた文の後ろに足す。取り直したときに二重に入らないよう、1行目がすでにあれば何もしない */
internal fun mergeNote(memo: String, note: String): String = when {
    note.isBlank() || note.lineSequence().first() in memo -> memo
    memo.isBlank() -> note
    else -> memo + GAP + note
}

/**
 * 入力欄の内容を保存する。
 * @param before 入力欄が知っていた、書き換える前のメモ。実際のメモに続きがあれば、入力中に届いた自動の文なので残す
 */
internal fun applyEdit(current: String, before: String, after: String): String {
    val arrived = when {
        before.isEmpty() -> current
        current.startsWith(before + GAP) -> current.removePrefix(before + GAP)
        else -> ""
    }
    return when {
        arrived.isEmpty() -> after
        after.isEmpty() -> arrived
        else -> after + GAP + arrived
    }
}

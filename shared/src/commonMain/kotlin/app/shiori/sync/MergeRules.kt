package app.shiori.sync

import app.shiori.data.FolderRow
import app.shiori.data.SyncedBookmark

// 2つの端末で違う内容になった行の、どちらを残すか。大きいほうを残す。
// デスクトップ版（Rust）も同じ決まりで動くので、変えるときは sync-spec の説明書と例も直す。
//
// 時刻を変えずに書き換えるところ（輪になったフォルダを外す、古い削除済みの中身を捨てる）は、書き換えたあとの行が
// 勝つようにしてある。負けると、古いファイルが残っている限り、同期のたびに戻しては直すのを繰り返してしまう。
// 画像の縦横比と metaPending は、端末ごとに違ってよいので比べない。

internal val bookmarkOrder: Comparator<SyncedBookmark> =
    compareBy<SyncedBookmark>({ it.row.updatedAt }, { it.row.deletedAt == null }, { it.row.url.isEmpty() })
        .then { a, b -> compareTexts(a.contents(), b.contents()) }

internal val folderOrder: Comparator<FolderRow> =
    compareBy<FolderRow>({ it.updatedAt }, { it.deletedAt == null }, { it.parentId == null })
        .then { a, b -> compareTexts(a.contents(), b.contents()) }

private fun SyncedBookmark.contents() = with(row) {
    listOf(
        url, memo, title, folderId, sourceUrl, sourceKey, description, siteName, imageUrl, iconUrl,
        siteColor, titleEdited, createdAt, deletedAt,
    )
} + tags

private fun FolderRow.contents() = listOf(name, parentId, colorIndex, position, deletedAt)

/** 前から順に文字列として比べる。null は空の文字列、文字の順はUTF-16 */
private fun compareTexts(a: List<Any?>, b: List<Any?>): Int =
    a.zip(b) { x, y -> x?.toString().orEmpty().compareTo(y?.toString().orEmpty()) }.firstOrNull { it != 0 } ?: a.size.compareTo(b.size)

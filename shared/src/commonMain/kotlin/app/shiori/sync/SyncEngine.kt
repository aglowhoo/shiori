package app.shiori.sync

import app.shiori.data.ArticleTime
import app.shiori.data.BookmarkRepository
import app.shiori.data.FolderRow
import app.shiori.data.ShioriDao
import app.shiori.data.SyncedBookmark
import kotlin.time.Clock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * 端末ごとの内容をまとめたファイル。端末は自分のファイルだけを書き、ほかの端末のファイルは読むだけにする。
 * こうすると、同時に同期しても書き込みがぶつからない。
 */
@Serializable
data class Snapshot(
    val format: Int,
    val device: String,
    val bookmarks: List<SyncedBookmark> = emptyList(),
    val folders: List<FolderRow> = emptyList(),
    /** 保存した本文と消した本文。ブックマークとは別に、新しい操作を残す */
    val articles: List<ArticleTime> = emptyList(),
)

internal const val SNAPSHOT_FORMAT = 1
internal const val DEVICE_PREFIX = "device-"
internal const val ARTICLE_PREFIX = "article-"
private const val SAVED_AT = "savedAt"

/**
 * 置き場所にある各端末の内容と、この端末の内容を合わせる。
 * 同じブックマークがどちらでも変わっていたら、あとで変えたほうを残す。
 *
 * デスクトップ版と同じ結果になるよう、決まりは sync-spec の説明書と例に合わせる。
 */
class SyncEngine(
    private val dao: ShioriDao,
    private val repository: BookmarkRepository,
    private val deviceId: suspend () -> String,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** 読んだファイル。中身が変わっていなければ読み直さない */
    private val cache = mutableMapOf<String, Pair<String, Snapshot>>()

    /** 別のアカウントでログインし直したとき */
    fun reset() = cache.clear()

    suspend fun sync(remote: RemoteFiles) {
        val files = remote.list()
        val snapshots = files.filter { it.name.startsWith(DEVICE_PREFIX) }.map { file ->
            cache[file.id]?.takeIf { it.first == file.version }?.second
                ?: decode(remote.read(file.id)).also { cache[file.id] = file.version to it }
        }
        if (snapshots.any { it.format > SNAPSHOT_FORMAT }) throw SyncException(SyncProblem.NewerApp)
        merge(snapshots)
        tidy()
        syncArticles(remote, snapshots, files.filter { it.name.startsWith(ARTICLE_PREFIX) })
        upload(remote, files)
    }

    private fun decode(data: ByteArray): Snapshot = try {
        json.decodeFromString(data.decodeToString())
    } catch (e: SerializationException) {
        throw SyncException(SyncProblem.Other, "同期のファイルを読めません", e)
    } catch (e: IllegalArgumentException) {
        throw SyncException(SyncProblem.Other, "同期のファイルを読めません", e)
    }

    /** ほかの端末で新しくなったものを入れる */
    private suspend fun merge(snapshots: List<Snapshot>) {
        val local = localBookmarks().associateBy { it.row.id }
        val newest = snapshots.flatMap { it.bookmarks }.groupBy { it.row.id }.values.map { it.maxWith(bookmarkOrder) }
        val incoming = newest.filter { b -> local[b.row.id].let { it == null || bookmarkOrder.compare(b, it) > 0 } }
        dao.putSynced(incoming)
        repository.fetchPending(incoming.filter { it.row.metaPending && it.row.deletedAt == null }.map { it.row.id })

        val localFolders = dao.allFolders().associateBy { it.id }
        val folders = snapshots.flatMap { it.folders }.groupBy { it.id }.values.map { it.maxWith(folderOrder) }
        dao.putFolders(folders.filter { f -> localFolders[f.id].let { it == null || folderOrder.compare(f, it) > 0 } })
    }

    private suspend fun localBookmarks(): List<SyncedBookmark> {
        val tags = dao.allTags().groupBy({ it.bookmarkId }, { it.tag })
        return dao.allBookmarks().sortedBy { it.id }.map { SyncedBookmark(it, tags[it.id].orEmpty()) }
    }

    /** 2台で別々に変えたせいで起きる食い違いを直す。どの端末でも同じ結果になるように決める */
    private suspend fun tidy() {
        val now = now()
        val folders = dao.allFolders().associateBy { it.id }
        suspend fun live() = dao.allBookmarks().filter { it.deletedAt == null }

        // 同じページを2台で別々に保存していたら、先に保存したほうにまとめる
        live().filter { it.urlKey.isNotEmpty() }.groupBy { it.urlKey }.values.filter { it.size > 1 }.forEach { same ->
            val ids = same.sortedWith(compareBy({ it.createdAt }, { it.id })).map { it.id }
            dao.absorb(ids.first(), ids.drop(1), now)
        }

        // 消えたフォルダの中身は、1つ外側の残っているフォルダへ出す
        fun outer(id: String?): String? {
            var current = id
            repeat(folders.size + 1) {
                val folder = folders[current ?: return null] ?: return current
                if (folder.deletedAt == null) return current
                current = folder.parentId
            }
            return null
        }
        live().filter { it.folderId != null && folders[it.folderId]?.deletedAt != null }
            .forEach { dao.move(listOf(it.id), outer(it.folderId), now) }
        folders.values.filter { it.deletedAt == null && it.parentId != null && folders[it.parentId]?.deletedAt != null }
            .forEach { dao.setFolderParent(it.id, outer(it.parentId), now) }

        // 親子が輪になっていたら、輪の中でいちばん新しく動かしたフォルダを外へ出す
        val parents = dao.allFolders().filter { it.deletedAt == null }.associate { it.id to it.parentId }
        val updated = folders.mapValues { it.value.updatedAt }
        val cut = mutableSetOf<String>()
        parents.keys.forEach { start ->
            val path = mutableListOf<String>()
            var current: String? = start
            while (current != null && current !in path && current !in cut) {
                path += current
                current = parents[current]
            }
            if (current != null && current in path) {
                val ring = path.subList(path.indexOf(current), path.size)
                val last = ring.maxWith(compareBy({ updated[it] ?: 0 }, { it }))
                cut += last
                dao.detachFolder(last)
            }
        }
    }

    /**
     * 保存した本文を送り、届いた本文を入れる。
     * ブックマークの変更とは別に、本文ごとにいちばん新しい操作（保存か削除）に合わせる
     */
    private suspend fun syncArticles(remote: RemoteFiles, snapshots: List<Snapshot>, files: List<RemoteFile>) {
        // 2台が同時に送ると同じ名前のファイルができるので、新しいものだけ残す
        val byBookmark = files.groupBy { it.name.removePrefix(ARTICLE_PREFIX) }.mapValues { (_, same) ->
            val sorted = same.sortedByDescending { it.savedAt() ?: -1 }
            sorted.drop(1).forEach { remote.delete(it.id) }
            sorted.first()
        }
        val rows = dao.allBookmarks().associateBy { it.id }
        val have = dao.articleTimes().associateBy { it.bookmarkId }
        // 時刻が同じなら、消したほうより保存したほうを選ぶ
        val newest = (snapshots.flatMap { it.articles } + have.values).groupBy { it.bookmarkId }
            .mapValues { (_, same) -> same.maxWith(compareBy({ it.savedAt }, { !it.deleted })) }
        (newest.keys + byBookmark.keys).forEach { id ->
            val want = newest[id]
            val mine = have[id]
            val file = byBookmark[id]
            val row = rows[id]
            when {
                // ブックマークを消したか、まだ届いていない。消したものなら置き場所からも消す
                row == null || row.deletedAt != null -> if (row != null && file != null) remote.delete(file.id)
                want == null -> Unit
                want.deleted -> {
                    if (mine != null && !mine.deleted) repository.dropArticle(id, want.savedAt)
                    if (file != null) remote.delete(file.id)
                }
                mine == want -> if (file?.savedAt() != want.savedAt) {
                    val data = repository.exportArticle(id) ?: return@forEach
                    val properties = mapOf(SAVED_AT to want.savedAt.toString())
                    if (file == null) remote.create(ARTICLE_PREFIX + id, data, properties) else remote.update(file.id, data, properties)
                }
                // ほかの端末が送り終えるまでは、手元のものをそのまま置いておく
                file?.savedAt() == want.savedAt -> repository.importArticle(id, want.savedAt, remote.read(file.id))
            }
        }
    }

    private suspend fun upload(remote: RemoteFiles, files: List<RemoteFile>) {
        val device = deviceId()
        val snapshot = Snapshot(
            format = SNAPSHOT_FORMAT,
            device = device,
            bookmarks = localBookmarks(),
            folders = dao.allFolders().sortedBy { it.id },
            articles = dao.articleTimes().sortedBy { it.bookmarkId },
        )
        val name = "$DEVICE_PREFIX$device.json"
        val mine = files.filter { it.name == name }
        mine.drop(1).forEach { remote.delete(it.id) }
        val file = mine.firstOrNull()
        // 前に送ったものと同じなら送らない
        if (file != null && cache[file.id]?.second == snapshot) return
        val data = json.encodeToString(snapshot).encodeToByteArray()
        val sent = if (file == null) remote.create(name, data) else remote.update(file.id, data)
        cache[sent.id] = sent.version to snapshot
    }
}

private fun RemoteFile.savedAt() = properties[SAVED_AT]?.toLongOrNull()

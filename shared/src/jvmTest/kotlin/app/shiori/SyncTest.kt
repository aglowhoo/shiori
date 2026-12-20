package app.shiori

import androidx.room3.Room
import app.shiori.data.ArticleResult
import app.shiori.data.ArticleRow
import app.shiori.data.ArticleSource
import app.shiori.data.BookmarkRepository
import app.shiori.data.BookmarkRow
import app.shiori.data.FetchResult
import app.shiori.data.FolderRow
import app.shiori.data.ShioriDatabase
import app.shiori.data.SyncedBookmark
import app.shiori.data.buildShiori
import app.shiori.model.ArticleBlock
import app.shiori.model.Bookmark
import app.shiori.model.RichText
import app.shiori.sync.RemoteFile
import app.shiori.sync.RemoteFiles
import app.shiori.sync.SyncEngine
import app.shiori.sync.SyncException
import app.shiori.sync.SyncProblem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Googleドライブの代わり。メモリの中に置く */
internal class MemoryDrive : RemoteFiles {
    val files = linkedMapOf<String, Triple<String, ByteArray, Map<String, String>>>()
    private val versions = mutableMapOf<String, Int>()
    var writes = 0
    private var next = 0

    override suspend fun list() = files.map { (id, f) -> RemoteFile(id, f.first, "${versions[id]}", f.third) }
    override suspend fun read(id: String) = files.getValue(id).second
    override suspend fun create(name: String, data: ByteArray, properties: Map<String, String>): RemoteFile {
        val id = "f${next++}"
        files[id] = Triple(name, data, properties)
        versions[id] = 1
        writes++
        return RemoteFile(id, name, "1", properties)
    }
    override suspend fun update(id: String, data: ByteArray, properties: Map<String, String>): RemoteFile {
        val name = files.getValue(id).first
        files[id] = Triple(name, data, properties)
        versions[id] = versions.getValue(id) + 1
        writes++
        return RemoteFile(id, name, "${versions[id]}", properties)
    }
    override suspend fun delete(id: String) {
        files.remove(id)
    }
}

/** 同期する端末1台。データベースも本文も別々に持つ */
private class Device(val name: String, scope: CoroutineScope) {
    val db = Room.inMemoryDatabaseBuilder<ShioriDatabase>().buildShiori(Dispatchers.IO)
    var article: ArticleResult = ArticleResult.Found("本文")
    private val articles = object : ArticleSource {
        override suspend fun fetch(id: String, url: String) = article
        override suspend fun parse(id: String, html: String) = listOf(ArticleBlock.Words(RichText(html)))
        override suspend fun keepOnly(ids: Set<String>) = Unit
    }
    val repo = BookmarkRepository(db.dao(), { FetchResult.Unavailable }, scope, articles = articles)
    val engine = SyncEngine(db.dao(), repo, { name })

    suspend fun sync(drive: MemoryDrive) = engine.sync(drive)

    /** ページ情報の取得が終わるまで待つ */
    suspend fun bookmarks(): List<Bookmark> = withTimeout(5000) { repo.bookmarks.first { list -> list.none { it.isLoading } } }

    suspend fun one(url: String) = bookmarks().single { it.url == url }
}

class SyncTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val drive = MemoryDrive()
    private val a = Device("a", scope)
    private val b = Device("b", scope)

    @AfterTest fun close() {
        scope.cancel()
        a.db.close()
        b.db.close()
    }

    /** 時刻で新しさを比べるので、操作の間を空ける */
    private suspend fun later() = delay(5)

    private suspend fun syncAll() {
        a.sync(drive)
        b.sync(drive)
        a.sync(drive)
    }

    @Test fun sendsBookmarksFoldersAndTags() = runBlocking {
        val folder = a.repo.createFolder("読む", 2)
        val id = a.repo.add("https://example.com/a", folderId = folder).id
        a.bookmarks()
        a.repo.addTag(id, "あとで")
        a.repo.setMemo(id, "", "メモ")
        syncAll()

        val got = b.one("https://example.com/a")
        assertEquals(listOf("あとで"), got.tags)
        assertEquals("メモ", got.memo)
        assertEquals(folder, got.folderId)
        assertEquals(listOf("読む"), b.repo.folders.first().map { it.name })
    }

    @Test fun laterEditWins() = runBlocking {
        val id = a.repo.add("https://example.com/a").id
        a.bookmarks()
        syncAll()
        b.repo.setTitle(id, "Bで付けた題名")
        later()
        a.repo.setTitle(id, "Aで付けた題名")
        b.sync(drive)
        a.sync(drive)
        b.sync(drive)
        assertEquals("Aで付けた題名", a.one("https://example.com/a").title)
        assertEquals("Aで付けた題名", b.one("https://example.com/a").title)
    }

    @Test fun deletionStaysDeletedAfterCleanup() = runBlocking {
        val id = a.repo.add("https://example.com/a").id
        a.bookmarks()
        syncAll()
        later()
        a.repo.delete(listOf(id))
        // 30日たって中身を捨てても、Bの古い内容で生き返らない
        a.db.dao().purgeDeleted(before = Long.MAX_VALUE)
        syncAll()
        assertTrue(a.repo.bookmarks.first().isEmpty())
        assertTrue(b.repo.bookmarks.first().isEmpty())
    }

    @Test fun samePageSavedOnBothBecomesOne() = runBlocking {
        val first = a.repo.add("https://example.com/a").id
        a.repo.setMemo(first, "", "Aのメモ")
        later()
        val second = b.repo.add("https://example.com/a").id
        b.repo.setMemo(second, "", "Bのメモ")
        a.bookmarks()
        b.bookmarks()
        syncAll()
        b.sync(drive)
        for (device in listOf(a, b)) {
            val kept = device.bookmarks().single()
            assertEquals(first, kept.id)
            assertEquals("Aのメモ\n\nBのメモ", kept.memo)
        }
    }

    @Test fun foldersMovedIntoEachOtherDoNotLoop() = runBlocking {
        val x = a.repo.createFolder("X", 0)
        val y = a.repo.createFolder("Y", 1)
        syncAll()
        a.repo.moveFolder(x, y)
        later()
        b.repo.moveFolder(y, x)
        syncAll()
        b.sync(drive)
        val parentsA = a.repo.folders.first().associate { it.id to it.parentId }
        val parentsB = b.repo.folders.first().associate { it.id to it.parentId }
        assertEquals(parentsA, parentsB)
        assertTrue(parentsA[x] == null || parentsA[y] == null)
    }

    @Test fun bookmarkInDeletedFolderComesOut() = runBlocking {
        val folder = a.repo.createFolder("X", 0)
        syncAll()
        val id = b.repo.add("https://example.com/a").id
        b.bookmarks()
        later()
        b.repo.move(listOf(id), folder)
        a.repo.deleteFolder(folder)
        syncAll()
        b.sync(drive)
        assertNull(a.one("https://example.com/a").folderId)
        assertNull(b.one("https://example.com/a").folderId)
    }

    @Test fun articlesTravelAndDeletionFollows() = runBlocking {
        a.repo.add("https://example.com/a")
        val bookmark = a.bookmarks().single()
        syncAll()
        a.repo.saveArticle(bookmark)
        // Bがあとでメモを書いても、Aで保存した本文は消えない
        later()
        b.repo.setMemo(bookmark.id, "", "Bのメモ")
        syncAll()
        b.sync(drive)
        assertTrue(b.one(bookmark.url).hasArticle)
        assertTrue(a.one(bookmark.url).hasArticle)
        assertEquals("Bのメモ", a.one(bookmark.url).memo)
        assertEquals(1, drive.files.values.count { it.first.startsWith("article-") })

        later()
        b.repo.deleteArticle(bookmark.id)
        syncAll()
        assertTrue(!a.one(bookmark.url).hasArticle)
        assertEquals(0, drive.files.values.count { it.first.startsWith("article-") })
    }

    /** 時計が3分進んだ端末から届いたものを、この端末で変えても、前の内容に戻らない */
    @Test fun editsSurviveWhenOtherClockIsAhead() = runBlocking {
        val ahead = System.currentTimeMillis() + 180_000
        val dao = a.db.dao()
        val rows = listOf("edit", "tag", "move", "delete", "article").map { id ->
            SyncedBookmark(BookmarkRow(id, "https://example.com/$id", "example.com/$id", metaPending = false, createdAt = ahead, updatedAt = ahead))
        }
        dao.putSynced(rows)
        dao.putFolders(listOf(FolderRow("f", "前の名前", 0, 0, ahead), FolderRow("gone", "消す", 0, 1, ahead)))
        dao.putArticle(ArticleRow("article", "前の本文", ahead))
        syncAll()

        b.repo.setTitle("edit", "新しい題名")
        b.repo.setMemo("edit", "", "新しいメモ")
        b.repo.addTag("tag", "タグ")
        b.repo.move(listOf("move"), "f")
        b.repo.delete(listOf("delete"))
        b.repo.updateFolder("f", "新しい名前", 1)
        b.repo.deleteFolder("gone")
        b.repo.deleteArticle("article")
        b.sync(drive)
        syncAll()
        for (device in listOf(a, b)) {
            val now = device.bookmarks().associateBy { it.id }
            assertEquals("新しい題名", now.getValue("edit").title)
            assertEquals("新しいメモ", now.getValue("edit").memo)
            assertEquals(listOf("タグ"), now.getValue("tag").tags)
            assertEquals("f", now.getValue("move").folderId)
            assertTrue("delete" !in now)
            assertTrue(!now.getValue("article").hasArticle)
            assertEquals(listOf("新しい名前"), device.repo.folders.first().map { it.name })
        }

        // 消した時刻も進んでいる。そのあとで保存し直した本文は残る
        b.repo.saveArticle(b.one("https://example.com/article"))
        b.sync(drive)
        syncAll()
        for (device in listOf(a, b)) assertTrue(device.one("https://example.com/article").hasArticle)
    }

    @Test fun nothingSentWhenNothingChanged() = runBlocking {
        a.repo.add("https://example.com/a")
        a.bookmarks()
        syncAll()
        val writes = drive.writes
        syncAll()
        assertEquals(writes, drive.writes)
    }

    @Test fun refusesDataFromNewerApp() = runBlocking {
        drive.create("device-z.json", """{"format":99,"device":"z"}""".encodeToByteArray())
        val e = assertFailsWith<SyncException> { a.sync(drive) }
        assertEquals(SyncProblem.NewerApp, e.problem)
    }
}

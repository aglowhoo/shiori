package app.shiori

import androidx.room3.Room
import app.shiori.data.ArticleResult
import app.shiori.data.ArticleRow
import app.shiori.data.ArticleSource
import app.shiori.data.ArticleTime
import app.shiori.data.BookmarkRepository
import app.shiori.data.FetchResult
import app.shiori.data.FolderRow
import app.shiori.data.ShioriDao
import app.shiori.data.ShioriDatabase
import app.shiori.data.SyncedBookmark
import app.shiori.data.buildShiori
import app.shiori.data.mergeNote
import app.shiori.data.urlKey
import app.shiori.model.ArticleBlock
import app.shiori.sync.Snapshot
import app.shiori.sync.SyncEngine
import app.shiori.sync.SyncException
import app.shiori.sync.SyncProblem
import app.shiori.sync.bookmarkOrder
import app.shiori.sync.folderOrder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
private data class State(
    val bookmarks: List<SyncedBookmark> = emptyList(),
    val folders: List<FolderRow> = emptyList(),
    val articles: List<ArticleTime> = emptyList(),
    val error: String? = null,
)

@Serializable
private data class SyncCase(
    val name: String,
    val now: Long = 1000,
    val devices: List<State>,
    val idle: List<JsonObject> = emptyList(),
    val articleFiles: List<ArticleTime> = emptyList(),
    val expect: State,
)

@Serializable private data class UrlCase(val url: String, val key: String)
@Serializable private data class NoteCase(val name: String, val memo: String, val note: String, val result: String)
@Serializable private data class PurgeCase(val now: Long, val before: State, val after: State)

/** 本文の代わりに、短い文をそのまま送る */
private object PlainArticles : ArticleSource {
    override suspend fun fetch(id: String, url: String) = ArticleResult.Unreadable
    override suspend fun parse(id: String, html: String) = emptyList<ArticleBlock>()
    override suspend fun keepOnly(ids: Set<String>) = Unit
    override suspend fun pack(id: String, html: String) = html.encodeToByteArray()
    override suspend fun unpack(id: String, data: ByteArray) = data.decodeToString()
}

private suspend fun ShioriDao.fill(state: State) {
    putSynced(state.bookmarks)
    putFolders(state.folders)
    state.articles.forEach { putArticle(ArticleRow(it.bookmarkId, if (it.deleted) "" else "本文", it.savedAt)) }
}

private suspend fun ShioriDao.rows(): List<SyncedBookmark> =
    allBookmarks().sortedBy { it.id }.map { SyncedBookmark(it, tagsOf(it.id)) }

/** デスクトップ版（Rust）と共通の例を試す。例の読み方は sync-spec/README.md にある */
class SharedSpecTest {
    private val json = Json { ignoreUnknownKeys = true }
    private inline fun <reified T> load(name: String): T =
        json.decodeFromString(File(System.getProperty("shiori.spec"), name).readText())

    @Test fun urlKeys() = load<List<UrlCase>>("url-key.json").forEach { assertEquals(it.key, urlKey(it.url), it.url) }

    @Test fun notes() = load<List<NoteCase>>("note.json").forEach { assertEquals(it.result, mergeNote(it.memo, it.note), it.name) }

    @Test fun purge() = runBlocking {
        val case = load<PurgeCase>("purge.json")
        val db = Room.inMemoryDatabaseBuilder<ShioriDatabase>().buildShiori(Dispatchers.IO)
        db.dao().fill(case.before)
        db.dao().purgeDeleted(before = case.now - 30.days.inWholeMilliseconds)
        assertEquals(case.after.bookmarks, db.dao().rows())
        db.close()
    }

    @Test fun sync() = load<List<SyncCase>>("sync.json").forEach { case ->
        // どの端末から同期しても、ファイルがどの順に並んでいても、同じ結果になる
        for (order in permutations(case.devices.indices.toList())) {
            for (idle in listOf(case.idle, case.idle.reversed())) runBlocking { run(case, order, idle) }
        }
    }

    private suspend fun run(case: SyncCase, order: List<Int>, idle: List<JsonObject>) {
        val label = "${case.name} 順番$order"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val drive = MemoryDrive()
        idle.forEachIndexed { i, file ->
            val full = JsonObject(mapOf("format" to JsonPrimitive(1), "device" to JsonPrimitive("idle$i")) + file)
            drive.create("device-idle$i.json", full.toString().encodeToByteArray())
        }
        case.articleFiles.forEach {
            drive.create("article-${it.bookmarkId}", "本文".encodeToByteArray(), mapOf("savedAt" to "${it.savedAt}"))
        }
        val databases = order.map { Room.inMemoryDatabaseBuilder<ShioriDatabase>().buildShiori(Dispatchers.IO) }
        try {
            databases.zip(order) { db, i -> db.dao().fill(case.devices[i]) }
            val engines = databases.zip(order) { db, i ->
                val repo = BookmarkRepository(db.dao(), { FetchResult.Offline }, scope, articles = PlainArticles)
                SyncEngine(db.dao(), repo, { "$i" }, { case.now })
            }
            if (case.expect.error != null) {
                val before = databases.map { it.dao().rows() }
                val writes = drive.writes
                engines.forEach { engine ->
                    val e = assertFailsWith<SyncException>(label) { engine.sync(drive) }
                    assertEquals(SyncProblem.NewerApp, e.problem, label)
                }
                assertEquals(before, databases.map { it.dao().rows() }, label)
                assertEquals(writes, drive.writes, label)
                return
            }
            var rounds = 0
            do {
                val before = drive.writes
                engines.forEach { it.sync(drive) }
                assertTrue(++rounds < 8, "$label: いつまでも送り合っている")
            } while (drive.writes != before)
            databases.forEach { check(case, it.dao(), drive, label) }
        } finally {
            scope.cancel()
            databases.forEach { it.close() }
        }
    }

    private suspend fun check(case: SyncCase, dao: ShioriDao, drive: MemoryDrive, label: String) {
        // 端末ごとに違ってよいものは比べない
        fun List<SyncedBookmark>.shared() = map { it.copy(row = it.row.copy(imageRatio = null, metaPending = true)) }
        val rows = dao.rows()
        val folders = dao.allFolders().sortedBy { it.id }
        assertEquals(case.expect.bookmarks.sortedBy { it.row.id }.shared(), rows.shared(), label)
        assertEquals(case.expect.folders.sortedBy { it.id }, folders, label)
        val live = rows.filter { it.row.deletedAt == null }.map { it.row.id }
        val articles = dao.articleTimes().filter { !it.deleted && it.bookmarkId in live }
        assertEquals(case.expect.articles, articles.sortedBy { it.bookmarkId }, label)

        val files = drive.files.values
        assertEquals(
            case.expect.articles.associate { "article-${it.bookmarkId}" to "${it.savedAt}" }.toList(),
            files.filter { it.first.startsWith("article-") }.map { it.first to it.third["savedAt"] }.sortedBy { it.first }, label,
        )
        // 置き場所に手元より強い行が残っていると、同期のたびに書き換えが起きて止まらない
        files.filter { it.first.startsWith("device-") }.map { json.decodeFromString<Snapshot>(it.second.decodeToString()) }.forEach { snapshot ->
            snapshot.bookmarks.forEach { theirs ->
                assertTrue(bookmarkOrder.compare(theirs, rows.single { it.row.id == theirs.row.id }) <= 0, "$label: ${theirs.row.id}")
            }
            snapshot.folders.forEach { theirs ->
                assertTrue(folderOrder.compare(theirs, folders.single { it.id == theirs.id }) <= 0, "$label: ${theirs.id}")
            }
        }
    }

    private fun <T> permutations(list: List<T>): List<List<T>> =
        if (list.size <= 1) listOf(list) else list.flatMap { first -> permutations(list - first).map { listOf(first) + it } }
}

package app.shiori

import androidx.room3.Room
import app.shiori.data.ArticleResult
import app.shiori.data.ArticleSource
import app.shiori.data.BookmarkRepository
import app.shiori.data.FetchResult
import app.shiori.data.PageMeta
import app.shiori.data.PostLink
import app.shiori.data.SharedPost
import app.shiori.data.ShioriDatabase
import app.shiori.data.buildShiori
import app.shiori.data.inPlace
import app.shiori.data.matching
import app.shiori.data.tweetId
import app.shiori.model.ArticleBlock
import app.shiori.model.Place
import app.shiori.model.RichText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

class RepositoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.inMemoryDatabaseBuilder<ShioriDatabase>().buildShiori(Dispatchers.IO)
    private var result: FetchResult = FetchResult.Success(PageMeta(title = "取得した題名", imageUrl = "https://e.com/i.png"))
    private var post: SharedPost? = null
    private var article: ArticleResult = ArticleResult.Found("本文")
    private val articles = object : ArticleSource {
        override suspend fun fetch(id: String, url: String) = article
        override suspend fun parse(id: String, html: String) =
            listOf(ArticleBlock.Words(RichText("■取得した題名"), level = 1), ArticleBlock.Words(RichText(html)))
        override suspend fun keepOnly(ids: Set<String>) = Unit
    }
    private val repo = BookmarkRepository(db.dao(), { result }, scope, { url -> post.takeIf { tweetId(url) != null } }, articles)

    @AfterTest fun close() {
        scope.cancel()
        db.close()
    }

    private suspend fun loaded() = withTimeout(5000) {
        repo.bookmarks.first { list -> list.isNotEmpty() && list.none { it.isLoading } }
    }

    @Test fun addsToUnsortedAndFillsMeta() = runBlocking {
        repo.add("https://example.com/a", titleHint = "仮の題名")
        val b = loaded().single()
        assertEquals("取得した題名", b.title)
        assertNull(b.folderId)
        assertEquals("example.com", b.siteName)
    }

    @Test fun keepsHintWhenPageHasNoTitle() = runBlocking {
        result = FetchResult.Success(PageMeta())
        repo.add("https://example.com/a", titleHint = "仮の題名")
        assertEquals("仮の題名", loaded().single().title)
    }

    @Test fun doesNotDuplicateSamePage() = runBlocking {
        val first = repo.add("https://example.com/a")
        val second = repo.add("https://example.com/a?utm_source=x")
        assertTrue(second.alreadySaved)
        assertEquals(first.id, second.id)
    }

    @Test fun offlinePageIsRetriedLater() = runBlocking {
        result = FetchResult.Offline
        repo.add("https://example.com/a")
        assertTrue(repo.bookmarks.first().single().isLoading)
        result = FetchResult.Success(PageMeta(title = "後で取得"))
        repo.resumePendingWork()
        assertEquals("後で取得", loaded().single().title)
    }

    @Test fun refreshKeepsEditedTitle() = runBlocking {
        val id = repo.add("https://example.com/a").id
        loaded()
        repo.setTitle(id, "自分で付けた題名")
        repo.refreshMeta(id)
        withTimeout(5000) { repo.bookmarks.first { !it.single().isLoading } }
        assertEquals("自分で付けた題名", loaded().single().title)
    }

    private val tweet = "https://x.com/a/status/1"
    private fun post(vararg links: PostLink) = SharedPost("A（@a）", "A（@a）\n本文", links.toList(), imageUrl = null)

    @Test fun postWithoutLinkIsSavedItself() = runBlocking {
        post = post()
        val id = repo.add(tweet).id
        loaded()
        repo.setMemo(id, "", "あとで読む")
        assertEquals("あとで読む\n\nA（@a）\n本文", repo.bookmarks.first().single().memo)
        // 取り直しても二重に入らない
        result = FetchResult.Success(PageMeta(title = "取り直した題名"))
        repo.refreshMeta(id)
        val refreshed = withTimeout(5000) { repo.bookmarks.first { it.single().title == "取り直した題名" } }.single()
        assertEquals("あとで読む\n\nA（@a）\n本文", refreshed.memo)
        assertEquals(tweet, refreshed.url)
    }

    @Test fun postIsCompletedEvenIfItsPageCannotBeRead() = runBlocking {
        post = post()
        result = FetchResult.Unavailable
        repo.add(tweet)
        assertEquals("A（@a）", loaded().single().title)
    }

    @Test fun emptyPageOfXDoesNotReplaceThePost() = runBlocking {
        post = post()
        val id = repo.add(tweet).id
        assertEquals("https://e.com/i.png", loaded().single().imageUrl)
        result = FetchResult.Success(PageMeta(title = "X", iconUrl = "https://x.com/icon.png"))
        repo.refreshMeta(id)
        val b = withTimeout(5000) { repo.bookmarks.first { it.single().iconUrl != null } }.single()
        assertEquals(listOf("A（@a）", "X", "https://e.com/i.png"), listOf(b.title, b.siteName, b.imageUrl))
    }

    @Test fun linkInPostIsSavedInstead() = runBlocking {
        post = post(PostLink("https://example.com/post", "A（@a）\n読んだ"))
        val id = repo.add(tweet).id
        val b = loaded().single()
        assertEquals(listOf(id, "https://example.com/post", tweet, "A（@a）\n読んだ"), listOf(b.id, b.url, b.sourceUrl, b.memo))
        // 同じポストも、中の記事も、保存済みと分かる
        assertEquals(id, repo.add("$tweet?s=20").id)
        assertEquals(id, repo.add("https://example.com/post").id)
    }

    @Test fun linkAlreadySavedIsMerged() = runBlocking {
        val old = repo.add("https://example.com/post").id
        loaded()
        repo.setMemo(old, "", "前のメモ")
        post = post(PostLink("https://example.com/post", "A（@a）\n読んだ"))
        val shared = repo.add(tweet).id
        val merged = withTimeout(5000) { repo.merged.first { it.isNotEmpty() } }
        assertEquals(mapOf(shared to old), merged)
        // まとめたあとに届いた、パネルで書いたメモも失わない
        repo.setMemo(shared, "", "今のメモ")
        val b = loaded().single()
        assertEquals("今のメモ\n\n前のメモ\n\nA（@a）\n読んだ", b.memo)
    }

    @Test fun otherLinksCanBePicked() = runBlocking {
        post = post(PostLink("https://example.com/1", "A（@a）\nhttps://example.com/2"), PostLink("https://example.com/2", "A（@a）\nhttps://example.com/1"))
        val id = repo.add(tweet).id
        val choice = withTimeout(5000) { repo.choices.first { id in it } }.getValue(id)
        val first = loaded().single()
        repo.setMemo(id, "", "自分")
        repo.addLink(choice, choice.links[1], folderId = null, memoFrom = repo.bookmarks.first().single())
        repo.addLink(choice, choice.links[1], folderId = null, memoFrom = first)
        val second = loaded().first { it.id != id }
        assertEquals(2, loaded().size)
        assertEquals("自分\n\nA（@a）\nhttps://example.com/1", second.memo)
        // あとから書き足したメモは、一緒に選んだものにも入る
        repo.shareMemo(choice, loaded().first { it.id == id }, "自分", "自分で書いた", listOf(second))
        assertEquals(
            setOf("自分で書いた\n\nA（@a）\nhttps://example.com/1", "自分で書いた\n\nA（@a）\nhttps://example.com/2"),
            loaded().map { it.memo }.toSet(),
        )
    }

    @Test fun savesArticleAndRemembersPosition() = runBlocking {
        repo.add("https://example.com/a")
        val b = loaded().single()
        article = ArticleResult.Offline
        assertEquals(ArticleResult.Offline, repo.saveArticle(b))
        assertNull(repo.article(b))

        article = ArticleResult.Found("本文")
        repo.saveArticle(b)
        assertTrue(loaded().single().hasArticle)
        assertEquals(emptySet(), repo.savingArticles.value)
        // 題名と同じ見出しは、画面の題名と重なるので省く
        assertEquals(listOf("本文"), repo.article(b)!!.blocks.map { (it as ArticleBlock.Words).text.text })

        repo.setReadingPosition(b.id, 12, 34)
        withTimeout(5000) { while (repo.article(b)!!.position != 12) delay(10) }
        // 取り直しても、読んでいたところは忘れない。失敗したら前の本文を残す
        article = ArticleResult.Found("新しい本文")
        repo.saveArticle(b)
        assertEquals(12 to 34, repo.article(b)!!.let { it.position to it.offset })
        article = ArticleResult.Unreadable
        repo.saveArticle(b)
        assertEquals("新しい本文", (repo.article(b)!!.blocks.single() as ArticleBlock.Words).text.text)

        repo.deleteArticle(b.id)
        assertFalse(repo.bookmarks.first().single().hasArticle)
    }

    @Test fun deletingFolderReturnsItemsToUnsorted() = runBlocking {
        val id = repo.add("https://example.com/a").id
        val folder = repo.createFolder("技術", 0)
        repo.move(listOf(id), folder)
        assertEquals(1, repo.bookmarks.first().inPlace(Place.InFolder(folder)).size)
        repo.deleteFolder(folder)
        assertTrue(repo.folders.first().isEmpty())
        assertEquals(1, repo.bookmarks.first().inPlace(Place.Unsorted).size)
    }

    @Test fun deletingInnerFolderMovesContentsOut() = runBlocking {
        val id = repo.add("https://example.com/a").id
        val outer = repo.createFolder("外", 0)
        val middle = repo.createFolder("中", 1, outer)
        val inner = repo.createFolder("内", 2, middle)
        repo.move(listOf(id), middle)
        repo.deleteFolder(middle)
        assertEquals(outer, repo.bookmarks.first().single().folderId)
        assertEquals(mapOf(outer to null, inner to outer), repo.folders.first().associate { it.id to it.parentId })
        repo.moveFolder(inner, null)
        assertNull(repo.folders.first().first { it.id == inner }.parentId)
    }

    @Test fun deleteCanBeUndoneWithTags() = runBlocking {
        val id = repo.add("https://example.com/a").id
        repo.addTag(id, "設計")
        repo.delete(listOf(id))
        assertTrue(repo.bookmarks.first().isEmpty())
        // 削除したページは新しく追加し直せる
        assertFalse(repo.add("https://example.com/a").alreadySaved)
        repo.restore(listOf(id))
        assertEquals(listOf("設計"), repo.bookmarks.first().first { it.id == id }.tags)
    }

    @Test fun searchMatchesAllWords() = runBlocking {
        val id = repo.add("https://example.com/a").id
        loaded()
        repo.addTag(id, "Kotlin")
        repo.setMemo(id, "", "あとで読む")
        val all = repo.bookmarks.first()
        assertEquals(1, all.matching("kotlin　読む").size)
        assertEquals(0, all.matching("kotlin ない").size)
        // 日本語キーボードのまま打った全角の英字や、かなの違いでも見つかる
        assertEquals(1, all.matching("＃ＫＯＴＬＩＮ").size)
        assertEquals(1, all.matching("アトデ").size)
    }
}

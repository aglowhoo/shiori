package app.shiori.data

import app.shiori.model.Article
import app.shiori.model.ArticleBlock
import app.shiori.model.Bookmark
import app.shiori.model.Folder
import app.shiori.model.hostOf
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class PageMeta(
    val title: String = "",
    val description: String = "",
    val siteName: String = "",
    val imageUrl: String? = null,
    val iconUrl: String? = null,
    /** サイトらしい色（ARGB）。分からなければ null */
    val siteColor: Int? = null,
)

sealed interface FetchResult {
    data class Success(val meta: PageMeta) : FetchResult
    /** ページがない、HTMLではないなど。再試行しても変わらない */
    data object Unavailable : FetchResult
    /** 圏外など。次の機会に再試行する */
    data object Offline : FetchResult
}

fun interface PageMetaFetcher {
    suspend fun fetch(url: String): FetchResult
}

/**
 * Xのポストから読み取った内容
 * @property note メモに入れる本文
 * @property links ポストの中のURL。あれば、ポストの代わりにこちらをブックマークする
 */
data class SharedPost(val title: String, val note: String, val links: List<PostLink>, val imageUrl: String?)

/** @property note [url] をブックマークしたときのメモ。本文からこのURLだけを抜いたもの */
data class PostLink(val url: String, val note: String) {
    fun isFor(bookmark: Bookmark) = urlKey(bookmark.url) == urlKey(url)
}

/** 共有したポストにURLが複数あり、どれをブックマークするか選べる */
data class PostChoice(val postUrl: String, val links: List<PostLink>)

/** ポスト以外のURLや、読めなかったときは null */
fun interface PostReader {
    suspend fun read(url: String): SharedPost?
}

data class AddResult(val id: String, val alreadySaved: Boolean)

/**
 * @param scope 画面を閉じても続けたい処理（ページ情報の取得など）を動かすスコープ
 */
class BookmarkRepository(
    private val dao: ShioriDao,
    private val fetcher: PageMetaFetcher,
    private val scope: CoroutineScope,
    private val posts: PostReader = PostReader { null },
    private val articles: ArticleSource? = null,
) {
    private val fetchSlots = Semaphore(4)
    private val memoOrder = Mutex()

    /**
     * ポストの中のURLがすでに保存済みで、そちらにまとめたときの「元のID → まとめた先のID」。
     * 開いている画面が、まとめた先を表示し直すために使う。
     */
    val merged: StateFlow<Map<String, String>> field = MutableStateFlow(emptyMap())

    /** 共有したブックマークのID → 選べるURL */
    val choices: StateFlow<Map<String, PostChoice>> field = MutableStateFlow(emptyMap())

    /** 本文を保存している最中のブックマーク */
    val savingArticles: StateFlow<Set<String>> field = MutableStateFlow(emptySet())

    // 読んでいる位置を覚えるたびに知らせが来るので、保存した本文が増減したときだけ流す
    private val articleIds = dao.articleIds().map { it.toSet() }.distinctUntilChanged()

    val bookmarks: Flow<List<Bookmark>> = combine(dao.bookmarks(), dao.tags(), articleIds) { rows, tags, saved ->
        val tagsById = tags.groupBy({ it.bookmarkId }, { it.tag })
        rows.map { it.toModel(tagsById[it.id].orEmpty(), hasArticle = it.id in saved) }
    }

    /** 同期し直すきっかけ。ブックマーク、タグ、フォルダ、保存した本文のどれかが変わると流れる */
    val changes: Flow<Unit> = combine(dao.bookmarks(), dao.tags(), dao.folders(), articleIds) { _, _, _, _ -> }

    val folders: Flow<List<Folder>> = dao.folders().map { rows ->
        // 親が見つからないフォルダは、隠れてしまわないように外側へ出す
        val ids = rows.mapTo(mutableSetOf()) { it.id }
        rows.map { Folder(it.id, it.name, it.colorIndex, it.parentId.takeIf(ids::contains)) }
    }

    suspend fun add(url: String, titleHint: String = "", folderId: String? = null): AddResult {
        val now = now()
        val row = BookmarkRow(
            id = newId(), url = url, urlKey = urlKey(url), title = titleHint,
            folderId = folderId, createdAt = now, updatedAt = now,
        )
        val existing = dao.insertIfNew(row)
        if (existing != null) {
            // 同じポストをもう一度共有したら、前に選ばなかったURLを選び直せるようにする
            if (tweetId(url) != null) scope.launch { posts.read(url)?.let { offerChoice(existing.id, url, it) } }
            return AddResult(existing.id, alreadySaved = true)
        }
        scope.launch { fetchMeta(row.id) }
        return AddResult(row.id, alreadySaved = false)
    }

    /** 起動時に呼ぶ。圏外で取得できなかったページ情報を取り直し、古い削除済みデータを片付ける */
    fun resumePendingWork() {
        scope.launch {
            dao.purgeDeleted(before = now() - 30.days.inWholeMilliseconds)
            // 「元に戻す」は消した直後だけなので、起動し直したら本文はもう要らない
            dao.deleteArticlesOfDeleted()
            cleanArticles()
            dao.pendingIds().forEach { id -> launch { fetchMeta(id) } }
        }
    }

    fun refreshMeta(id: String) {
        scope.launch {
            dao.setMetaPending(id, true)
            fetchMeta(id)
        }
    }

    private suspend fun fetchMeta(id: String) = fetchSlots.withPermit {
        val saved = dao.bookmark(id)?.takeIf { it.metaPending } ?: return@withPermit
        val post = posts.read(saved.url)
        val link = post?.links?.firstOrNull()
        if (post != null) offerChoice(id, saved.url, post)
        if (link != null) {
            val existing = dao.followLink(id, link.url, urlKey(link.url), link.note, now())
            if (existing != null) {
                merged.update { it + (id to existing) }
                return@withPermit
            }
        } else if (post != null) {
            dao.addNote(id, post.note, now())
        }
        val row = dao.bookmark(id) ?: return@withPermit
        // ポストのページが読めなくても、中身が取れていれば保存を完成させる
        val fallback = post?.takeIf { link == null }?.let { PageMeta(it.title, siteName = "X", imageUrl = it.imageUrl) }
        val fetched = fetcher.fetch(row.url)
        val page = (fetched as? FetchResult.Success)?.meta
        val result = when {
            fallback == null -> fetched
            page == null -> FetchResult.Success(fallback)
            // Xのページは、題名が「X」だけの空の枠を返すことがある。前に取れた画像は残す
            page.title.isBlank() || page.title == "X" -> FetchResult.Success(
                fallback.copy(imageUrl = fallback.imageUrl ?: page.imageUrl ?: row.imageUrl, iconUrl = page.iconUrl, siteColor = page.siteColor),
            )
            else -> fetched
        }
        when (result) {
            is FetchResult.Success -> with(result.meta) {
                dao.setMeta(id, title, description, siteName.ifBlank { hostOf(row.url) }, imageUrl, iconUrl, siteColor, now())
            }
            FetchResult.Unavailable -> dao.setMetaPending(id, false)
            FetchResult.Offline -> Unit
        }
    }

    private fun offerChoice(id: String, postUrl: String, post: SharedPost) {
        if (post.links.size > 1) choices.update { it + (id to PostChoice(postUrl, post.links)) }
    }

    /**
     * ポストの中の別のURLもブックマークする。
     * @param memoFrom 同じパネルで保存したもの。自分で書いたメモがあれば写す
     */
    suspend fun addLink(choice: PostChoice, link: PostLink, folderId: String?, memoFrom: Bookmark?) {
        val now = now()
        val row = BookmarkRow(
            id = newId(), url = link.url, urlKey = urlKey(link.url), memo = mergeNote(memoFrom?.let(choice::ownMemo).orEmpty(), link.note),
            sourceUrl = choice.postUrl, sourceKey = urlKey(choice.postUrl),
            folderId = folderId, createdAt = now, updatedAt = now,
        )
        if (dao.insertLinkIfNew(row)) scope.launch { fetchMeta(row.id) }
    }

    /** 同じポストから保存したブックマークに、[from] で自分が書いたメモを写す */
    suspend fun shareMemo(choice: PostChoice, from: Bookmark, before: String, after: String, to: List<Bookmark>) {
        setMemo(from.id, before, after)
        val edited = from.copy(memo = dao.bookmark(from.id)?.memo ?: return)
        to.forEach { other ->
            val note = choice.links.firstOrNull { it.isFor(other) }?.note ?: return@forEach
            dao.setMemo(other.id, mergeNote(choice.ownMemo(edited), note), now())
        }
    }

    /** 本文を端末に保存する。画面を閉じても続ける */
    suspend fun saveArticle(bookmark: Bookmark): ArticleResult = scope.async {
        val source = articles ?: return@async ArticleResult.Unreadable
        savingArticles.update { it + bookmark.id }
        try {
            fetchSlots.withPermit { source.fetch(bookmark.id, bookmark.url) }.also { result ->
                val current = dao.bookmark(bookmark.id)
                // 保存している間に消されたり、別のURLに変わったりしていたら入れない
                if (result is ArticleResult.Found && current?.url == bookmark.url) {
                    val before = dao.article(bookmark.id)
                    val at = maxOf(now(), (dao.articleTime(bookmark.id) ?: 0) + 1)
                    dao.putArticle(ArticleRow(bookmark.id, result.html, at, before?.position ?: 0, before?.offset ?: 0))
                }
            }
        } finally {
            savingArticles.update { it - bookmark.id }
        }
    }.await()

    suspend fun article(bookmark: Bookmark): Article? {
        val row = dao.article(bookmark.id) ?: return null
        val blocks = articles?.parse(row.bookmarkId, row.html) ?: return null
        // 題名は画面の一番上に出すので、本文の最初にも同じ見出しがあれば省く
        val first = blocks.firstOrNull() as? ArticleBlock.Words
        val repeatsTitle = first != null && first.level in 1..3 && lettersOf(first.text.text).let { it.length > 3 && it in lettersOf(bookmark.title) }
        return Article(if (repeatsTitle) blocks.drop(1) else blocks, row.savedAt, row.position, row.offset)
    }

    /** 画面を閉じるときに呼ぶので、画面の都合で取り消されないようにする */
    fun setReadingPosition(id: String, position: Int, offset: Int) {
        scope.launch { dao.setReadingPosition(id, position, offset) }
    }

    suspend fun deleteArticle(id: String) {
        dao.deleteArticle(id, now())
        cleanArticles()
    }

    /** 同期で送るため、本文と画像を1つにまとめる */
    suspend fun exportArticle(id: String): ByteArray? {
        val row = dao.article(id) ?: return null
        return articles?.pack(id, row.html)
    }

    /** ほかの端末で保存した本文を入れる。読んでいた位置はこの端末のものを残す */
    suspend fun importArticle(id: String, savedAt: Long, data: ByteArray) {
        val source = articles ?: return
        savingArticles.update { it + id }
        try {
            val html = source.unpack(id, data)
            val before = dao.article(id)
            if (dao.bookmark(id)?.deletedAt == null) {
                dao.putArticle(ArticleRow(id, html, savedAt, before?.position ?: 0, before?.offset ?: 0))
            }
        } finally {
            savingArticles.update { it - id }
        }
        cleanArticles()
    }

    /** ほかの端末で本文を消したとき。[at] は消した時刻 */
    suspend fun dropArticle(id: String, at: Long) {
        dao.deleteArticle(id, at)
        cleanArticles()
    }

    /** ほかの端末から、ページ情報をまだ取れていないブックマークが届いたとき */
    fun fetchPending(ids: Collection<String>) {
        ids.forEach { id -> scope.launch { fetchMeta(id) } }
    }

    /** 本文のなくなったブックマークの画像を消す */
    private suspend fun cleanArticles() {
        articles?.keepOnly(dao.articleIds().first().toSet() + savingArticles.value)
    }

    suspend fun setImageRatio(id: String, ratio: Float) = dao.setImageRatio(id, ratio)
    suspend fun setTitle(id: String, title: String) = dao.setTitle(id, title.trim(), now())
    /** @param before 書き換える前のメモとして画面が知っていた内容 */
    suspend fun setMemo(id: String, before: String, after: String) =
        memoOrder.withLock { dao.editMemo(merged.value[id] ?: id, before, after, now()) }
    suspend fun addTag(id: String, tag: String) = dao.addTag(id, tag, now())
    suspend fun removeTag(id: String, tag: String) = dao.removeTag(id, tag, now())

    // SQLiteの変数の上限を超えないよう分割する
    suspend fun move(ids: Collection<String>, folderId: String?) =
        ids.chunked(500).forEach { dao.move(it, folderId, now()) }

    suspend fun delete(ids: Collection<String>) =
        ids.chunked(500).forEach { dao.setDeleted(it, now(), now()) }

    suspend fun restore(ids: Collection<String>) =
        ids.chunked(500).forEach { dao.setDeleted(it, null, now()) }

    suspend fun createFolder(name: String, colorIndex: Int, parentId: String? = null): String {
        val id = newId()
        dao.insertFolder(FolderRow(id, name.trim(), colorIndex, dao.nextFolderPosition(), now(), parentId = parentId))
        return id
    }

    suspend fun updateFolder(id: String, name: String, colorIndex: Int) =
        dao.updateFolder(id, name.trim(), colorIndex, now())

    suspend fun moveFolder(id: String, parentId: String?) = dao.setFolderParent(id, parentId, now())

    suspend fun deleteFolder(id: String) = dao.deleteFolder(id, now())

    private fun now() = Clock.System.now().toEpochMilliseconds()

    @OptIn(ExperimentalUuidApi::class)
    private fun newId() = Uuid.random().toString()
}

/** メモのうち、自分で書いた部分 */
private fun PostChoice.ownMemo(bookmark: Bookmark): String {
    val note = links.firstOrNull { it.isFor(bookmark) }?.note.orEmpty()
    return if (note.isEmpty()) bookmark.memo else bookmark.memo.replace(note, "").trim()
}

private fun lettersOf(text: String) = text.filter(Char::isLetterOrDigit)

private fun BookmarkRow.toModel(tags: List<String>, hasArticle: Boolean) = Bookmark(
    id = id, url = url, title = title, description = description, siteName = siteName,
    imageUrl = imageUrl, imageRatio = imageRatio, iconUrl = iconUrl, siteColor = siteColor, memo = memo, sourceUrl = sourceUrl,
    folderId = folderId, tags = tags, isLoading = metaPending, createdAt = createdAt, hasArticle = hasArticle,
)

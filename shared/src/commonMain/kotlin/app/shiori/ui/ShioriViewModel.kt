package app.shiori.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shiori.data.ArticleResult
import app.shiori.data.BookmarkRepository
import app.shiori.data.SettingsRepository
import app.shiori.data.canSaveArticle
import app.shiori.data.inPlace
import app.shiori.data.matching
import app.shiori.data.normalizeTag
import app.shiori.data.parseTypedUrl
import app.shiori.data.tagsByUse
import app.shiori.model.Bookmark
import app.shiori.model.CardStyle
import app.shiori.model.TapAction
import app.shiori.model.Folder
import app.shiori.model.FolderTree
import app.shiori.model.Place
import app.shiori.model.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 一覧の絞り込みと選択の状態 */
data class Browse(
    val place: Place = Place.All,
    val query: String = "",
    val tags: Set<String> = emptySet(),
    val selected: Set<String> = emptySet(),
)

data class HomeState(
    val isReady: Boolean = false,
    val browse: Browse = Browse(),
    val cardStyle: CardStyle = CardStyle.Natural,
    val tapAction: TapAction = TapAction.Detail,
    val visible: List<Bookmark> = emptyList(),
    val all: List<Bookmark> = emptyList(),
    val folders: List<Folder> = emptyList(),
    /** 今いる場所で使われているタグ */
    val placeTags: List<String> = emptyList(),
    val counts: Map<String?, Int> = emptyMap(),
    /** 本文を保存している最中のブックマーク */
    val savingArticles: Set<String> = emptySet(),
) {
    val tree = FolderTree(folders)
    val currentFolder: Folder? get() = (browse.place as? Place.InFolder)?.let { tree.find(it.folderId) }

    /** 今いる場所で棚に出す階層 */
    val placeLevel: String? get() = tree.levelOf(currentFolder?.id)

    /** 「戻る」で移る場所。いちばん外側のフォルダや未整理からは、すべてに戻る */
    val outerPlace: Place get() = currentFolder?.parentId?.let { Place.InFolder(it) } ?: Place.All

    fun folderOf(bookmark: Bookmark): Folder? = tree.find(bookmark.folderId)
}

class Message(val text: String, val undo: (suspend () -> Unit)? = null)

class ShioriViewModel(
    private val repo: BookmarkRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val browse = MutableStateFlow(Browse())

    val state: StateFlow<HomeState> = combine(
        repo.bookmarks, repo.folders, browse, combine(settings.cardStyle, settings.tapAction, ::Pair), repo.savingArticles,
    ) { all, folders, browse, (cardStyle, tapAction), savingArticles ->
        val inPlace = all.inPlace(browse.place)
        HomeState(
            isReady = true,
            browse = browse,
            cardStyle = cardStyle,
            tapAction = tapAction,
            visible = inPlace.filter { it.tags.containsAll(browse.tags) }.matching(browse.query),
            all = all,
            folders = folders,
            placeTags = inPlace.tagsByUse(),
            counts = all.groupingBy { it.folderId }.eachCount(),
            savingArticles = savingArticles,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeState())

    /** ほかのブックマークにまとめられて、なくなったID → まとめた先 */
    val merged = repo.merged

    private val messageChannel = Channel<Message>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    fun goTo(place: Place) = browse.update { it.copy(place = place, tags = emptySet(), selected = emptySet()) }
    fun search(query: String) = browse.update { it.copy(query = query) }
    fun toggleTagFilter(tag: String) = browse.update { it.copy(tags = it.tags.toggle(tag)) }
    fun toggleSelected(id: String) = browse.update { it.copy(selected = it.selected.toggle(id)) }
    fun clearSelection() = browse.update { it.copy(selected = emptySet()) }

    /** URLとして読み取れなければfalse */
    fun addTyped(input: String): Boolean {
        val url = parseTypedUrl(input) ?: return false
        viewModelScope.launch {
            // フォルダを開いているときは、そのフォルダに入れる
            val folderId = (browse.value.place as? Place.InFolder)?.folderId
            val result = repo.add(url, folderId = folderId)
            if (result.alreadySaved) show("このページはすでに保存されています")
        }
        return true
    }

    fun move(ids: Set<String>, folder: Folder?) {
        val before = state.value.all.filter { it.id in ids && it.folderId != folder?.id }
        clearSelection()
        if (before.isEmpty()) return
        viewModelScope.launch {
            repo.move(before.map { it.id }, folder?.id)
            show("${folder?.name ?: "未整理"}に移しました") {
                before.groupBy { it.folderId }.forEach { (folderId, items) -> repo.move(items.map { it.id }, folderId) }
            }
        }
    }

    fun delete(ids: Set<String>) {
        clearSelection()
        viewModelScope.launch {
            repo.delete(ids)
            show("${ids.size}件を削除しました") { repo.restore(ids) }
        }
    }

    /** 選んだブックマークの本文を端末に保存する */
    fun saveArticles(ids: Set<String>) {
        val targets = state.value.all.filter { it.id in ids && it.canSaveArticle }
        clearSelection()
        viewModelScope.launch {
            if (targets.isEmpty()) return@launch show("Xのポストの本文は、メモに入っています")
            val results = targets.map { async { repo.saveArticle(it) } }.awaitAll()
            val saved = results.count { it is ArticleResult.Found }
            show(
                when {
                    saved == targets.size -> if (saved == 1) "本文を保存しました" else "${saved}件の本文を保存しました"
                    saved > 0 -> "${targets.size}件のうち${saved}件の本文を保存しました"
                    ArticleResult.Offline in results -> failureText(ArticleResult.Offline)
                    else -> failureText(ArticleResult.Unreadable)
                },
            )
        }
    }

    /** @return うまくいかなかったときの説明。保存できたら null */
    suspend fun saveArticle(bookmark: Bookmark): String? =
        repo.saveArticle(bookmark).takeIf { it !is ArticleResult.Found }?.let(::failureText)

    private fun failureText(result: ArticleResult) =
        if (result == ArticleResult.Offline) "ページにつながりませんでした。電波のよい場所でもう一度お試しください" else "本文を取り出せないページでした"

    suspend fun article(bookmark: Bookmark) = repo.article(bookmark)
    fun setReadingPosition(id: String, position: Int, offset: Int) = repo.setReadingPosition(id, position, offset)

    fun deleteArticle(id: String) {
        viewModelScope.launch {
            repo.deleteArticle(id)
            show("保存した本文を消しました")
        }
    }

    /** フォルダを別のフォルダの中に移す。[parentId] が null なら、いちばん外側に出す */
    fun moveFolder(folder: Folder, parentId: String?) {
        val tree = state.value.tree
        if (!tree.canMove(folder.id, parentId)) return
        val parent = tree.find(parentId)
        viewModelScope.launch {
            repo.moveFolder(folder.id, parentId)
            show(if (parent == null) "${folder.name}を外側に出しました" else "${folder.name}を${parent.name}の中に移しました") {
                repo.moveFolder(folder.id, folder.parentId)
            }
        }
    }

    fun createFolder(name: String, colorIndex: Int, parentId: String?, moveIds: Set<String>) {
        viewModelScope.launch {
            val id = repo.createFolder(name, colorIndex, parentId)
            if (moveIds.isNotEmpty()) move(moveIds, Folder(id, name.trim(), colorIndex))
        }
    }

    fun updateFolder(folder: Folder) {
        viewModelScope.launch { repo.updateFolder(folder.id, folder.name, folder.colorIndex) }
    }

    fun deleteFolder(folder: Folder) {
        val parent = state.value.tree.find(folder.parentId)
        goTo(if (parent == null) Place.Unsorted else Place.InFolder(parent.id))
        viewModelScope.launch {
            repo.deleteFolder(folder.id)
            show("${folder.name}を削除し、中身を${parent?.name ?: "未整理"}に戻しました")
        }
    }

    fun setTitle(id: String, title: String) {
        viewModelScope.launch { repo.setTitle(id, title) }
    }

    fun setMemo(id: String, before: String, after: String) {
        viewModelScope.launch { repo.setMemo(id, before, after) }
    }

    fun addTag(id: String, input: String) {
        val tag = normalizeTag(input) ?: return
        viewModelScope.launch { repo.addTag(id, tag) }
    }

    fun removeTag(id: String, tag: String) {
        viewModelScope.launch { repo.removeTag(id, tag) }
    }

    fun setFolder(id: String, folderId: String?) {
        viewModelScope.launch { repo.move(listOf(id), folderId) }
    }

    fun refresh(id: String) = repo.refreshMeta(id)

    fun setImageRatio(id: String, ratio: Float) {
        viewModelScope.launch { repo.setImageRatio(id, ratio) }
    }

    fun setTheme(theme: ThemeMode) {
        viewModelScope.launch { settings.setTheme(theme) }
    }

    fun setCardStyle(style: CardStyle) {
        viewModelScope.launch { settings.setCardStyle(style) }
    }

    fun setTapAction(action: TapAction) {
        viewModelScope.launch { settings.setTapAction(action) }
    }

    fun undo(message: Message) {
        viewModelScope.launch { message.undo?.invoke() }
    }

    private suspend fun show(text: String, undo: (suspend () -> Unit)? = null) =
        messageChannel.send(Message(text, undo))
}

private fun Set<String>.toggle(value: String) = if (value in this) this - value else this + value

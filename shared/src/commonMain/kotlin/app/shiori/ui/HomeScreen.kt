package app.shiori.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.shiori.data.headline
import app.shiori.data.urlKey
import app.shiori.model.Bookmark
import app.shiori.model.CardStyle
import app.shiori.model.Folder
import app.shiori.model.Place
import app.shiori.model.TapAction
import app.shiori.model.coverColor
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

internal val CornerCut = 44.dp
private val CoverShape = CutCornerCover(CornerCut)
private val FolderGhostShape = SlipShape()
private val GhostShape = CutCornerCover(30.dp)

/** フォルダの作成・編集ダイアログに渡す内容 */
private data class FolderEdit(val folder: Folder?, val level: String? = null, val moveIds: Set<String> = emptySet())

@Composable
fun HomeScreen(
    vm: ShioriViewModel,
    state: HomeState,
    greeting: Boolean,
    onGreeted: () -> Unit,
    cover: CoverTransition,
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val browse = state.browse
    val haptics = LocalHapticFeedback.current
    val tapSlop = with(LocalDensity.current) { 16.dp.toPx() }
    val drag = remember { DragState(tapSlop) }
    val snackbar = remember { SnackbarHostState() }
    var searching by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var folderEdit by remember { mutableStateOf<FolderEdit?>(null) }

    fun closeSearch() {
        searching = false
        vm.search("")
    }

    PlatformBackHandler(browse.selected.isNotEmpty() || searching || browse.place != Place.All) {
        when {
            browse.selected.isNotEmpty() -> vm.clearSelection()
            searching -> closeSearch()
            else -> vm.goTo(state.outerPlace)
        }
    }
    LaunchedEffect(Unit) {
        vm.messages.collectLatest { message ->
            val result = snackbar.showSnackbar(
                message.text,
                actionLabel = if (message.undo != null) "元に戻す" else null,
                duration = if (message.undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) vm.undo(message)
        }
    }
    LaunchedEffect(drag.hovered) {
        if (drag.hovered != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    // 棚に出ている階層。新しいフォルダは、ここに作る
    var level by remember { mutableStateOf<String?>(null) }

    fun drop() {
        val ids = drag.ids
        val folder = drag.folder
        when (val target = drag.hovered) {
            DropTarget.Root -> folder?.let { vm.moveFolder(it, null) }
            DropTarget.Unsorted -> vm.move(ids, null)
            is DropTarget.Into ->
                if (folder != null) vm.moveFolder(folder, target.folderId)
                else state.tree.find(target.folderId)?.let { vm.move(ids, it) }
            DropTarget.NewFolder -> folderEdit = FolderEdit(null, level, ids)
            // 動かさずに離したら、選択の操作とみなす
            null -> if (!drag.hasMoved) drag.cover?.let { vm.toggleSelected(it.id) }
        }
        drag.stop()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.statusBarsPadding()) {
            when {
                browse.selected.isNotEmpty() -> SelectionHeader(
                    count = browse.selected.size,
                    hasLevels = state.folders.any { it.parentId != null },
                    onClose = vm::clearSelection,
                    onSaveArticles = { vm.saveArticles(browse.selected) },
                    onDelete = { vm.delete(browse.selected) },
                )
                searching -> SearchHeader(browse.query, vm::search, ::closeSearch)
                else -> PlaceHeader(
                    state,
                    onSettings = onSettings,
                    onSearch = { searching = true },
                    onAdd = { adding = true },
                    onLeave = { vm.goTo(state.outerPlace) },
                    onEditFolder = { folderEdit = FolderEdit(it) },
                )
            }
            if (state.placeTags.isNotEmpty()) TagFilter(state.placeTags, browse.tags, vm::toggleTagFilter)

            if (state.isReady && state.visible.isEmpty()) {
                EmptyMessage(state, Modifier.weight(1f), onAdd = { adding = true })
            } else {
                key(browse.place) {
                    BookmarkGrid(
                        vm, state, drag, cover, Modifier.weight(1f),
                        onOpen = onOpen,
                        onLift = { bookmark, at ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val selected = browse.selected
                            drag.start(if (bookmark.id in selected) selected else setOf(bookmark.id), bookmark, at)
                        },
                        onDrop = ::drop,
                    )
                }
            }
        }

        Shelf(
            state, drag, greeting, onGreeted,
            onGo = vm::goTo,
            onMoveSelected = { vm.move(browse.selected, it) },
            onNewFolder = { folderEdit = FolderEdit(null, it, browse.selected) },
            onDrop = ::drop,
            onLevel = { level = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = ShelfHeight + 46.dp),
        )
        DragGhost(drag, state.cardStyle)
        FolderGhost(drag)
    }

    if (adding) AddUrlDialog(
        place = state.currentFolder?.name ?: "未整理",
        isSaved = { url -> state.all.any { urlKey(it.url) == urlKey(url) } },
        onAdd = vm::addTyped,
        onDismiss = { adding = false },
    )
    folderEdit?.let { edit ->
        FolderDialog(
            folder = edit.folder,
            defaultColor = state.folders.size % FolderColors.size,
            // まだ中にフォルダのないフォルダを見ているときは、その中にも作れるようにする
            places = listOfNotNull(
                (edit.level to (state.tree.find(edit.level)?.name ?: "いちばん外側")),
                state.currentFolder?.takeIf { edit.moveIds.isEmpty() && it.id != edit.level && state.tree.canAddTo(it.id) }
                    ?.let { it.id to it.name },
            ),
            contentsGoTo = state.tree.find(edit.folder?.parentId)?.name ?: "未整理",
            onSave = { name, color, place ->
                if (edit.folder == null) {
                    vm.createFolder(name, color, place, edit.moveIds)
                } else {
                    vm.updateFolder(edit.folder.copy(name = name, colorIndex = color))
                }
            },
            onDelete = edit.folder?.let { folder -> { vm.deleteFolder(folder) } },
            onDismiss = { folderEdit = null },
        )
    }
}

@Composable
private fun HeaderRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().height(68.dp).padding(start = 20.dp, end = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

@Composable
private fun PlaceHeader(
    state: HomeState,
    onSettings: () -> Unit,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
    onLeave: () -> Unit,
    onEditFolder: (Folder) -> Unit,
) = HeaderRow {
    val colors = MaterialTheme.colorScheme
    val folder = state.currentFolder
    if (folder != null) {
        Ribbon(
            folderColor(folder.colorIndex),
            Modifier.align(Alignment.Top).padding(end = 6.dp),
            width = 16.dp,
            length = 46.dp,
        )
    }
    // 階層の中にいるときは、題名の上に外側のフォルダを出す。押すと1つ戻れる
    val path = when {
        folder == null || state.placeLevel == null -> null
        folder.parentId == null -> "すべて"
        else -> state.tree.pathTo(folder.parentId).joinToString(" / ") { it.name }
    }
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
            .then(if (path != null) Modifier.clickable(onClickLabel = "1つ外側へ戻る", onClick = onLeave) else Modifier),
    ) {
        if (path != null) {
            Text(
                "‹ $path",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val titleStyle = MaterialTheme.typography.headlineLarge.let { if (path != null) it.copy(fontSize = 25.sp, lineHeight = 31.sp) else it }
        Text(
            when (state.browse.place) {
                Place.All -> "すべて"
                Place.Unsorted -> "未整理"
                is Place.InFolder -> folder?.name.orEmpty()
            },
            style = titleStyle,
            color = colors.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // フォルダではボタンが増えるので、長い名前は小さくして収める
            autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = titleStyle.fontSize, stepSize = 1.sp),
        )
    }
    if (folder != null) {
        IconButton({ onEditFolder(folder) }) { Icon(ShioriIcons.Edit, "フォルダを編集", tint = colors.onBackground) }
    }
    IconButton(onSettings) { Icon(ShioriIcons.Tune, "設定", tint = colors.onBackground) }
    IconButton(onSearch) { Icon(ShioriIcons.Search, "検索", tint = colors.onBackground) }
    IconButton(
        onAdd,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = colors.primary,
            contentColor = colors.onPrimary,
        ),
    ) { Icon(ShioriIcons.Plus, "URLを追加") }
}

@Composable
private fun SelectionHeader(
    count: Int,
    hasLevels: Boolean,
    onClose: () -> Unit,
    onSaveArticles: () -> Unit,
    onDelete: () -> Unit,
) = HeaderRow {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.weight(1f)) {
        Text("${count}件を選択中", style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
        Text(
            if (hasLevels) "栞をタップで移動、長押しで中を開く" else "下の栞をタップすると移動します",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
    IconButton(onSaveArticles) { Icon(ShioriIcons.Keep, "本文を保存", tint = colors.onBackground) }
    IconButton(onDelete) { Icon(ShioriIcons.Trash, "削除", tint = colors.onBackground) }
    IconButton(onClose) { Icon(ShioriIcons.Close, "選択を解除", tint = colors.onBackground) }
}

@Composable
private fun SearchHeader(query: String, onChange: (String) -> Unit, onClose: () -> Unit) = HeaderRow {
    val focus = remember { FocusRequester() }
    // 日本語の変換が途切れないよう、入力中の文字は画面側で持つ
    var text by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    PlainField(
        text,
        { text = it; onChange(it) },
        placeholder = "題名、メモ、タグから検索",
        modifier = Modifier.weight(1f).focusRequester(focus),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
    IconButton(onClose) { Icon(ShioriIcons.Close, "検索を閉じる", tint = MaterialTheme.colorScheme.onBackground) }
}

@Composable
private fun TagFilter(tags: List<String>, selected: Set<String>, onToggle: (String) -> Unit) {
    LazyRow(
        Modifier.padding(bottom = 4.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(tags, key = { it }) { tag -> TagText(tag, tag in selected) { onToggle(tag) } }
    }
}

@Composable
fun TagText(tag: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        "#$tag",
        Modifier.clip(CircleShape)
            .background(if (selected) colors.primary else colors.background)
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
    )
}

@Composable
private fun BookmarkGrid(
    vm: ShioriViewModel,
    state: HomeState,
    drag: DragState,
    cover: CoverTransition,
    modifier: Modifier,
    onOpen: (String) -> Unit,
    onLift: (Bookmark, Offset) -> Unit,
    onDrop: () -> Unit,
) {
    // 段違いにするのは「画像に合わせる」だけ。ほかは行でそろう格子
    val gridded = state.cardStyle != CardStyle.Natural
    val headline = state.cardStyle == CardStyle.Headline
    val staggered = rememberLazyStaggeredGridState()
    val grid = rememberLazyGridState()
    val openPage = rememberOpenPage()
    // 先頭付近を見ているときに追加されたら、新しいものが見えるように戻す
    val newest = state.visible.firstOrNull()?.id
    var lastNewest by rememberSaveable { mutableStateOf(newest) }
    LaunchedEffect(newest) {
        if (newest != lastNewest) {
            if (gridded) {
                if (grid.firstVisibleItemIndex <= 2) grid.animateScrollToItem(0)
            } else {
                if (staggered.firstVisibleItemIndex <= 2) staggered.animateScrollToItem(0)
            }
        }
        lastNewest = newest
    }
    val selecting = state.browse.selected.isNotEmpty()
    val opensPage = state.tapAction == TapAction.OpenPage
    val tile: @Composable (Bookmark, Modifier) -> Unit = { bookmark, tileModifier ->
        // 押したときにしないほうの動きを、角のボタンに置く
        val corner = if (selecting || drag.isDragging) {
            null
        } else if (opensPage) {
            CornerAction(ShioriIcons.Info, "詳細を見る") { onOpen(bookmark.id) }
        } else {
            CornerAction(ShioriIcons.OpenPage, "ページを開く") { openPage(bookmark.url) }
        }
        val actions = TileActions(
            onClick = {
                when {
                    selecting -> vm.toggleSelected(bookmark.id)
                    opensPage -> openPage(bookmark.url)
                    else -> onOpen(bookmark.id)
                }
            },
            corner = corner,
            onSelect = { vm.toggleSelected(bookmark.id) },
            onLift = { onLift(bookmark, it) },
            onDrag = drag::moveTo,
            onDrop = onDrop,
            onCancel = drag::stop,
        )
        if (headline) {
            HeadlineRow(
                bookmark,
                folder = state.folderOf(bookmark),
                selected = bookmark.id in state.browse.selected,
                lifted = bookmark.id in drag.ids,
                saving = bookmark.id in state.savingArticles,
                modifier = tileModifier,
                actions = actions,
            )
        } else {
            BookmarkTile(
                bookmark,
                style = state.cardStyle,
                folder = state.folderOf(bookmark),
                selected = bookmark.id in state.browse.selected,
                lifted = bookmark.id in drag.ids,
                saving = bookmark.id in state.savingArticles,
                coverModifier = cover.modifier(bookmark.id, CornerCut),
                modifier = tileModifier,
                actions = actions,
                onRatio = { vm.setImageRatio(bookmark.id, it) },
            )
        }
    }
    // 最後のカードを選んだときも、せり上がった栞に隠れない高さ
    val padding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 200.dp)
    val columnGap = Arrangement.spacedBy(14.dp)
    if (gridded) {
        // 段違いの格子だと、列幅の端数で段が少しずつずれていくので、行でそろう格子を使う
        LazyVerticalGrid(
            // ヘッドラインはスマホでは1列。タブレットのように広ければ2列以上にする
            columns = GridCells.Adaptive(if (headline) 340.dp else 156.dp),
            state = grid,
            modifier = modifier.fillMaxWidth(),
            contentPadding = if (headline) PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 200.dp) else padding,
            horizontalArrangement = columnGap,
            verticalArrangement = Arrangement.spacedBy(if (headline) 2.dp else 24.dp),
        ) {
            gridItems(state.visible, key = { it.id }) { tile(it, Modifier.animateItem()) }
        }
    } else {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(156.dp),
            state = staggered,
            modifier = modifier.fillMaxWidth(),
            contentPadding = padding,
            horizontalArrangement = columnGap,
            verticalItemSpacing = 24.dp,
        ) {
            items(state.visible, key = { it.id }) { tile(it, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun BookmarkTile(
    bookmark: Bookmark,
    style: CardStyle,
    folder: Folder?,
    selected: Boolean,
    lifted: Boolean,
    saving: Boolean,
    coverModifier: Modifier,
    modifier: Modifier,
    actions: TileActions,
    onRatio: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val uniform = style == CardStyle.Uniform
    val scale by animateFloatAsState(if (selected) 0.94f else 1f)
    val alpha by animateFloatAsState(if (lifted) 0.35f else 1f)
    val bounds = remember { TileBounds() }

    Box(
        modifier.scale(scale).alpha(alpha)
            .onGloballyPositioned { bounds.coordinates = it },
    ) {
        Column(
            Modifier.clip(CoverShape).bookmarkGestures(bookmark.id, selected, bounds, actions),
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(bookmark.tileRatio(style)).then(coverModifier)) {
                Thumbnail(bookmark, Modifier.fillMaxSize(), onRatio = onRatio)
                if (folder != null) {
                    Ribbon(folderColor(folder.colorIndex), Modifier.align(Alignment.TopEnd).padding(end = 12.dp))
                }
                if (selected) {
                    Box(Modifier.fillMaxSize().background(Koiai.copy(alpha = 0.62f)), Alignment.Center) {
                        Icon(ShioriIcons.Check, null, Modifier.size(40.dp), tint = Color.White)
                    }
                }
            }
            Text(
                bookmark.displayTitle,
                Modifier.padding(top = 9.dp),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onBackground,
                minLines = if (uniform) 2 else 1,
                maxLines = if (uniform) 2 else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (!uniform && bookmark.memo.isNotBlank()) {
                Text(
                    bookmark.memo.trim(),
                    Modifier.padding(top = 3.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onBackground,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.padding(top = 3.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (saving) {
                    CircularProgressIndicator(Modifier.padding(end = 5.dp).size(11.dp), colors.onSurfaceVariant, 1.5.dp)
                } else if (bookmark.hasArticle) {
                    Icon(ShioriIcons.Read, "本文を保存済み", Modifier.padding(end = 4.dp).size(13.dp), colors.onSurfaceVariant)
                }
                Text(
                    (listOf(bookmark.displaySite) + bookmark.tags.map { "#$it" }).joinToString("  "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actions.corner != null) CornerButton(actions.corner)
    }
}

/** 角のボタン。押したときにしないほうの動き（ページを開く／詳細を見る）を置く */
private class CornerAction(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/** 一覧のブックマーク1件にできること。カードとヘッドラインで共通 */
private class TileActions(
    val onClick: () -> Unit,
    val corner: CornerAction?,
    val onSelect: () -> Unit,
    val onLift: (Offset) -> Unit,
    val onDrag: (Offset) -> Unit,
    val onDrop: () -> Unit,
    val onCancel: () -> Unit,
)

/** 持ち上げた位置を、画面全体の座標に直すための置き場所 */
private class TileBounds {
    var coordinates: LayoutCoordinates? = null
    fun toRoot(at: Offset) = coordinates?.takeIf { it.isAttached }?.localToRoot(at) ?: at
}

/** 押す、長押しで選ぶ、長押しのまま動かして運ぶ */
@Composable
private fun Modifier.bookmarkGestures(id: String, selected: Boolean, bounds: TileBounds, actions: TileActions): Modifier {
    // 動かしている間に作り直されても、最新の処理を呼ぶ
    val current by rememberUpdatedState(actions)
    return clickable(onClick = actions.onClick)
        .semantics {
            this.selected = selected
            onLongClick("選択") { current.onSelect(); true }
        }
        // clickableより内側に置く。外側だと、長押しのあと指を離したときにタップとしても扱われる
        .pointerInput(id) {
            detectDragGesturesAfterLongPress(
                onDragStart = { current.onLift(bounds.toRoot(it)) },
                onDrag = { change, _ -> change.consume(); current.onDrag(bounds.toRoot(change.position)) },
                onDragEnd = { current.onDrop() },
                onDragCancel = { current.onCancel() },
            )
        }
}

/** 落とした角に置くボタン。押せる範囲は三角より広く、48dpある */
@Composable
private fun CornerButton(action: CornerAction) {
    val touches = remember { MutableInteractionSource() }
    Box(Modifier.size(48.dp).clickable(touches, indication = null, role = Role.Button, onClick = action.onClick)) {
        Box(Modifier.size(CornerCut - 4.dp).clip(CutOffCorner).indication(touches, ripple()))
        Icon(
            action.icon, action.label,
            Modifier.padding(4.dp).size(17.dp),
            tint = MaterialTheme.colorScheme.onBackground,
        )
    }
}

private val HeadlineShape = RoundedCornerShape(14.dp)
private val IconShape = RoundedCornerShape(10.dp)

/** ヘッドライン表示の1行。ページのアイコン、題名（2行まで）、サイト名とタグ */
@Composable
private fun HeadlineRow(
    bookmark: Bookmark,
    folder: Folder?,
    selected: Boolean,
    lifted: Boolean,
    saving: Boolean,
    modifier: Modifier,
    actions: TileActions,
) {
    val colors = MaterialTheme.colorScheme
    val alpha by animateFloatAsState(if (lifted) 0.35f else 1f)
    val bounds = remember { TileBounds() }
    val line = remember(bookmark.url, bookmark.title, bookmark.siteName, bookmark.memo) { bookmark.headline() }

    Box(modifier.alpha(alpha).onGloballyPositioned { bounds.coordinates = it }) {
        Row(
            Modifier.fillMaxWidth().clip(HeadlineShape)
                .background(if (selected) colors.primary.copy(alpha = 0.14f) else Color.Transparent)
                .bookmarkGestures(bookmark.id, selected, bounds, actions)
                // 右は、角のボタンと栞の分を空ける
                .padding(start = 12.dp, top = 13.dp, bottom = 13.dp, end = 80.dp),
        ) {
            if (selected) {
                Box(Modifier.size(36.dp).background(colors.primary, IconShape), Alignment.Center) {
                    Icon(ShioriIcons.Check, null, Modifier.size(22.dp), tint = colors.onPrimary)
                }
            } else {
                SiteIcon(bookmark)
            }
            Column(Modifier.padding(start = 14.dp)) {
                Text(
                    line.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (saving) {
                        CircularProgressIndicator(Modifier.padding(end = 5.dp).size(11.dp), colors.onSurfaceVariant, 1.5.dp)
                    } else if (bookmark.hasArticle) {
                        Icon(ShioriIcons.Read, "本文を保存済み", Modifier.padding(end = 4.dp).size(13.dp), colors.onSurfaceVariant)
                    }
                    Text(
                        (listOf(line.byline) + bookmark.tags.map { "#$it" }).joinToString("  "),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (folder != null) {
            Ribbon(folderColor(folder.colorIndex), Modifier.align(Alignment.TopEnd).padding(end = 16.dp), width = 10.dp, length = 26.dp)
        }
        val corner = actions.corner
        if (corner != null) {
            // 題名の横の飾りに見えないよう、丸い地を敷いてボタンらしくする
            IconButton(
                corner.onClick,
                Modifier.align(Alignment.CenterEnd).padding(end = 26.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = colors.surface, contentColor = colors.onSurface),
            ) {
                Icon(corner.icon, corner.label, Modifier.size(22.dp))
            }
        }
    }
}

/** ページのアイコン。白い地に置いて、暗い色のアイコンも見えるようにする。なければサイトの色の地に頭文字 */
@Composable
private fun SiteIcon(bookmark: Bookmark) {
    var missing by remember(bookmark.iconUrl) { mutableStateOf(bookmark.iconUrl == null) }
    if (missing) {
        val paper = remember(bookmark.siteColor, bookmark.url) { Color(coverColor(bookmark)) }
        Box(Modifier.size(36.dp).background(paper, IconShape), Alignment.Center) {
            Text(bookmark.displaySite.take(1).uppercase(), style = MaterialTheme.typography.titleSmall, color = Color.White)
        }
    } else {
        Box(Modifier.size(36.dp).background(Color.White, IconShape), Alignment.Center) {
            AsyncImage(
                model = bookmark.iconUrl,
                contentDescription = null,
                modifier = Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)),
                onError = { missing = true },
            )
        }
    }
}

/** 指に付いてくる、持ち上げたブックマーク */
@Composable
private fun DragGhost(drag: DragState, style: CardStyle) {
    val bookmark = drag.cover ?: return
    val ratio = bookmark.tileRatio(style)
    val shrink by animateFloatAsState(if (drag.hovered != null) 0.72f else 1f)
    // 栞に重なったら、名前と赤い紐を隠さないところまで上に逃がす
    val gap = with(LocalDensity.current) { 12.dp.toPx() }
    val cordSpace = with(LocalDensity.current) { 22.dp.toPx() }
    val clearance by animateFloatAsState(
        drag.hoveredTop?.let { (drag.pointer.y - gap - (it - cordSpace)).coerceAtLeast(0f) } ?: 0f,
    )
    Box(
        Modifier.zIndex(1f)
            .offset {
                val w = 132.dp.toPx()
                val h = w / ratio
                IntOffset((drag.pointer.x - w / 2).roundToInt(), (drag.pointer.y - h - gap - clearance).roundToInt())
            }
            .graphicsLayer {
                scaleX = shrink
                scaleY = shrink
                rotationZ = -4f
                shadowElevation = 14.dp.toPx()
                shape = GhostShape
                clip = true
            }
            .width(132.dp).aspectRatio(ratio),
    ) {
        Thumbnail(bookmark, Modifier.fillMaxSize(), MaterialTheme.typography.labelMedium)
        if (drag.ids.size > 1) {
            Text(
                "${drag.ids.size}件",
                Modifier.align(Alignment.Center)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

/** 指に付いてくる、持ち上げたフォルダの栞 */
@Composable
private fun FolderGhost(drag: DragState) {
    val folder = drag.folder ?: return
    val color = folderColor(folder.colorIndex)
    // 栞に重なったら、名前と赤い紐を隠さないところまで上に逃がす
    val clearance by animateFloatAsState(drag.hoveredTop?.let { (drag.pointer.y - it).coerceAtLeast(0f) } ?: 0f)
    Box(
        Modifier.zIndex(1f)
            .offset {
                IntOffset(
                    (drag.pointer.x - 48.dp.toPx()).roundToInt(),
                    (drag.pointer.y - 110.dp.toPx() - clearance).roundToInt(),
                )
            }
            .graphicsLayer {
                rotationZ = -5f
                shadowElevation = 14.dp.toPx()
                shape = FolderGhostShape
                clip = true
            }
            .size(96.dp, 76.dp).background(color).padding(start = 10.dp, end = 10.dp, top = 24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            folder.name,
            style = MaterialTheme.typography.labelMedium,
            color = contentOn(color),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EmptyMessage(state: HomeState, modifier: Modifier, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val filtering = state.browse.query.isNotBlank() || state.browse.tags.isNotEmpty()
    val (title, body) = when {
        filtering -> "見つかりません" to "別の言葉で検索するか、タグの絞り込みを外してください。"
        state.all.isEmpty() -> "まだ何もありません" to "ブラウザなどの共有メニューで「Shioriに保存」を選ぶと、ここに届きます。"
        state.browse.place == Place.Unsorted -> "未整理はありません" to "共有したページは、まずここに入ります。"
        state.placeLevel != null && state.placeLevel == state.currentFolder?.id ->
            "直接入れたものはありません" to "下の栞から、中のフォルダを開けます。"
        else -> "このフォルダは空です" to "ブックマークを長押しして、下の栞まで運ぶと入ります。"
    }
    Column(
        modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = colors.onBackground, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        if (state.all.isEmpty() && !filtering) {
            Button(onAdd, Modifier.padding(top = 8.dp), shape = RoundedCornerShape(10.dp)) { Text("URLを追加") }
        }
    }
}

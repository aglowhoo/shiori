package app.shiori.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shiori.AppContainer
import app.shiori.data.PostChoice
import app.shiori.data.PostLink
import app.shiori.data.extractUrl
import app.shiori.data.titleHint
import app.shiori.model.Bookmark
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val AUTO_CLOSE_MILLIS = 4000L
/** 選ぶものがあるときは、読む時間を足す */
private const val CHOICE_CLOSE_MILLIS = 12000L

/**
 * 共有されたときに、元のアプリの上に重ねて出すパネル。
 * 開いた時点で保存は済んでいて、触らなければ自動で閉じる。
 */
@Composable
fun SavePanel(container: AppContainer, subject: String?, text: String, onClose: () -> Unit) {
    val repo = container.repository
    val url = remember(text) { extractUrl(text) }
    var savedId by rememberSaveable { mutableStateOf<String?>(null) }
    var alreadySaved by rememberSaveable { mutableStateOf(false) }
    var touched by rememberSaveable { mutableStateOf(false) }
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }

    LaunchedEffect(Unit) {
        if (url != null && savedId == null) {
            // パネルがすぐ閉じられても保存が途切れないよう、アプリ側のスコープで動かす
            val result = container.appScope.async { repo.add(url, titleHint(subject, text)) }.await()
            savedId = result.id
            alreadySaved = result.alreadySaved
        }
    }
    val openedAt = rememberSaveable { Clock.System.now().toEpochMilliseconds() }
    val choices by repo.choices.collectAsState()
    val choice = choices[savedId]
    LaunchedEffect(touched, choice != null) {
        if (!touched) {
            delay(if (choice == null) AUTO_CLOSE_MILLIS else CHOICE_CLOSE_MILLIS)
            visible.targetState = false
        }
    }
    LaunchedEffect(visible.isIdle, visible.currentState) {
        if (visible.isIdle && !visible.currentState) onClose()
    }

    val bookmarks by remember { repo.bookmarks }.collectAsState(emptyList())
    val folders by remember { repo.folders }.collectAsState(emptyList())
    val merged by repo.merged.collectAsState()
    val isMerged = savedId in merged
    // ポストの中から選んで保存したもの。最初のURLを外したら、残った中の先頭をパネルに出す
    val picked = choice?.links.orEmpty().mapNotNull { link -> bookmarks.find(link::isFor) }
    val bookmark = bookmarks.find { it.id == (merged[savedId] ?: savedId) } ?: picked.firstOrNull()
    val isNew = bookmark != null && bookmark.createdAt >= openedAt
    // 前から保存してあったものは、このパネルからは消したり書き換えたりしない
    val others = picked.filter { it.id != bookmark?.id && it.createdAt >= openedAt }

    Box(
        Modifier.fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "閉じる") {
                visible.targetState = false
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            val shape = RoundedCornerShape(20.dp)
            Column(
                Modifier.imePadding().navigationBarsPadding().padding(12.dp)
                    .widthIn(max = 520.dp).fillMaxWidth()
                    .shadow(16.dp, shape)
                    .background(MaterialTheme.colorScheme.surface, shape)
                    .clip(shape)
                    .pointerInput(Unit) {
                        // 中身の操作を邪魔せずに、触れたことだけを検知する
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            touched = true
                        }
                    }
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .padding(top = 16.dp),
            ) {
                if (url == null) {
                    Text(
                        "URLが見つかりません",
                        Modifier.padding(horizontal = 20.dp),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "保存できるのは、リンクを含む共有だけです。ページの共有メニューからもう一度お試しください。",
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val folder = folders.find { it.id == bookmark?.folderId }
                    Row(
                        Modifier.padding(start = 20.dp, end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(64.dp).clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            if (bookmark != null) {
                                Thumbnail(bookmark, Modifier.fillMaxSize(), MaterialTheme.typography.labelSmall)
                            }
                            if (folder != null) {
                                Ribbon(
                                    folderColor(folder.colorIndex),
                                    Modifier.align(Alignment.TopEnd).padding(end = 8.dp),
                                    width = 10.dp,
                                    length = 26.dp,
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            val place = folder?.name ?: "未整理"
                            Text(
                                when {
                                    bookmark == null -> "保存しています"
                                    alreadySaved || isMerged -> "${place}に保存済みです"
                                    else -> "${place}に保存しました"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                bookmark?.displayTitle ?: url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { visible.targetState = false }) { Text("閉じる") }
                    }
                    if (bookmark != null && choice != null) {
                        LinkPicker(
                            choice, bookmarks, openedAt,
                            onAdd = { links ->
                                container.appScope.launch {
                                    links.forEach { repo.addLink(choice, it, bookmark.folderId, bookmark.takeIf { isNew }) }
                                }
                            },
                            onRemove = { container.appScope.launch { repo.delete(listOf(it.id)) } },
                        )
                    }
                    if (bookmark != null) {
                        AutoSaveField(
                            key = bookmark.id,
                            value = bookmark.memo,
                            onSave = { before, after ->
                                // すぐに順番待ちに入れて、続けて保存しても書いた順に反映する
                                container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    if (choice == null || !isNew) repo.setMemo(bookmark.id, before, after)
                                    else repo.shareMemo(choice, bookmark, before, after, others)
                                }
                            },
                            placeholder = "メモを書く",
                            container = MaterialTheme.colorScheme.background,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            maxLines = 5,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth(),
                        )
                    }
                    if (bookmark != null && folders.isNotEmpty()) {
                        FolderPicker(folders, bookmark.folderId, Modifier.padding(top = 8.dp)) { folderId ->
                            container.appScope.launch { repo.move((others + bookmark).map { it.id }, folderId) }
                        }
                    } else {
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

/** ポストの中のURLの一覧。チェックしたものがブックマークになる */
@Composable
private fun LinkPicker(
    choice: PostChoice,
    bookmarks: List<Bookmark>,
    openedAt: Long,
    onAdd: (List<PostLink>) -> Unit,
    onRemove: (Bookmark) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val saved = choice.links.associateWith { link -> bookmarks.find(link::isFor) }
    val missing = choice.links.filter { saved[it] == null }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("ポスト内のURL", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        TextButton({ onAdd(missing) }, enabled = missing.isNotEmpty()) { Text("すべて選ぶ") }
    }
    Column(Modifier.heightIn(max = 192.dp).verticalScroll(rememberScrollState())) {
        saved.forEach { (link, bookmark) ->
            val checked = bookmark != null
            // 最後の1つは外せない。前から保存してあったものも、ここからは消さない
            val locked = bookmark != null && (bookmark.createdAt < openedAt || missing.size == choice.links.size - 1)
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(checked, enabled = !locked, role = Role.Checkbox) {
                        if (bookmark == null) onAdd(listOf(link)) else onRemove(bookmark)
                    }
                    .heightIn(min = 48.dp).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (checked) colors.primary else colors.background),
                    Alignment.Center,
                ) {
                    if (checked) Icon(ShioriIcons.Check, null, Modifier.size(16.dp), tint = colors.onPrimary)
                }
                Text(
                    link.url.substringAfter("://").removePrefix("www.").trimEnd('/'),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (checked) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

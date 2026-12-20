package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.shiori.data.canSaveArticle
import app.shiori.data.tagsByUse
import app.shiori.model.Bookmark
import kotlin.time.Clock
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    vm: ShioriViewModel,
    state: HomeState,
    bookmark: Bookmark,
    cover: CoverTransition,
    onRead: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val openPage = rememberOpenPage()
    val folder = state.folderOf(bookmark)
    var failure by remember(bookmark.id) { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(ShioriIcons.Back, "戻る", tint = colors.onBackground) }
            Spacer(Modifier.weight(1f))
            IconButton({ vm.refresh(bookmark.id) }, enabled = !bookmark.isLoading) {
                Icon(
                    ShioriIcons.Refresh,
                    "ページ情報を取り直す",
                    tint = if (bookmark.isLoading) colors.outline else colors.onBackground,
                )
            }
            IconButton({ vm.delete(setOf(bookmark.id)); onBack() }) {
                Icon(ShioriIcons.Trash, "削除", tint = colors.onBackground)
            }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)
                .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
        ) {
            Box(
                Modifier.padding(horizontal = 20.dp).fillMaxWidth().aspectRatio(bookmark.frameRatio.coerceAtLeast(1f))
                    .then(cover.modifier(bookmark.id, cut = 0.dp)),
            ) {
                Thumbnail(bookmark, Modifier.fillMaxSize(), type.headlineSmall, onRatio = { vm.setImageRatio(bookmark.id, it) })
                if (folder != null) {
                    Ribbon(
                        folderColor(folder.colorIndex),
                        Modifier.align(Alignment.TopEnd).padding(end = 24.dp),
                        width = 24.dp,
                        length = 62.dp,
                    )
                }
            }
            AutoSaveField(
                key = "title-${bookmark.id}",
                value = bookmark.title,
                onSave = { _, title -> vm.setTitle(bookmark.id, title.replace('\n', ' ')) },
                placeholder = bookmark.displayUrl,
                textStyle = type.headlineSmall,
                filled = false,
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp),
            )
            Text(
                "${bookmark.displaySite}  ${timeAgo(bookmark.createdAt)}に保存",
                Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp),
                style = type.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Row(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WideButton("ページを開く", ShioriIcons.OpenPage, colors.primary, colors.onPrimary) { openPage(bookmark.url) }
                if (bookmark.canSaveArticle || bookmark.hasArticle) {
                    ArticleButton(vm, bookmark, isSaving = bookmark.id in state.savingArticles, onRead, onFailure = { failure = it })
                }
            }
            failure?.let {
                Text(
                    it,
                    Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = type.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            bookmark.sourceUrl?.let { source ->
                TextButton({ openPage(source) }, Modifier.padding(start = 8.dp, top = 4.dp)) {
                    Text("元のポストを開く", color = colors.onSurfaceVariant)
                }
            }

            Heading("メモ")
            AutoSaveField(
                key = "memo-${bookmark.id}",
                value = bookmark.memo,
                onSave = { before, after -> vm.setMemo(bookmark.id, before, after) },
                placeholder = "気になった点や、あとで見返す理由",
                minLines = 3,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )

            Heading("タグ")
            TagEditor(
                tags = bookmark.tags,
                suggestions = remember(state.all) { state.all.tagsByUse() },
                onAdd = { vm.addTag(bookmark.id, it) },
                onRemove = { vm.removeTag(bookmark.id, it) },
            )

            Heading("フォルダ")
            FolderPicker(state.folders, bookmark.folderId) { vm.setFolder(bookmark.id, it) }

            if (bookmark.description.isNotBlank()) {
                Heading("ページの説明")
                Text(
                    bookmark.description,
                    Modifier.padding(horizontal = 20.dp),
                    style = type.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RowScope.WideButton(
    text: String,
    icon: ImageVector,
    container: Color,
    content: Color,
    isBusy: Boolean = false,
    onClick: () -> Unit,
) = Button(
    onClick = { if (!isBusy) onClick() },
    modifier = Modifier.weight(1f).height(50.dp),
    shape = RoundedCornerShape(10.dp),
    colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
    contentPadding = PaddingValues(horizontal = 12.dp),
) {
    if (isBusy) {
        CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), color = content, strokeWidth = 2.dp)
    } else {
        Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp))
    }
    Text(text, maxLines = 1)
}

/** 本文を端末に保存する。保存してあれば、それを読む */
@Composable
private fun RowScope.ArticleButton(
    vm: ShioriViewModel,
    bookmark: Bookmark,
    isSaving: Boolean,
    onRead: () -> Unit,
    onFailure: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    when {
        isSaving -> WideButton("保存中", ShioriIcons.Keep, colors.surface, colors.onSurface, isBusy = true) {}
        bookmark.hasArticle -> WideButton("本文を読む", ShioriIcons.Read, colors.surface, colors.onSurface, onClick = onRead)
        else -> WideButton("本文を保存", ShioriIcons.Keep, colors.surface, colors.onSurface) {
            onFailure(null)
            scope.launch { onFailure(vm.saveArticle(bookmark)) }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text,
    Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 10.dp),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onBackground,
)

@Composable
private fun TagEditor(
    tags: List<String>,
    suggestions: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var input by rememberSaveable { mutableStateOf("") }
    fun submit() {
        onAdd(input)
        input = ""
    }

    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tags.forEach { tag ->
                    Row(
                        Modifier.clip(CircleShape).background(colors.surfaceVariant)
                            .clickable(onClickLabel = "タグを外す") { onRemove(tag) }
                            .padding(start = 13.dp, end = 9.dp, top = 8.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("#$tag", style = MaterialTheme.typography.labelMedium, color = colors.onBackground)
                        Icon(ShioriIcons.Close, null, Modifier.size(13.dp), tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PlainField(
                input,
                { input = it },
                placeholder = "タグを追加",
                modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyMedium,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            IconButton(::submit, enabled = input.isNotBlank()) {
                Icon(
                    ShioriIcons.Plus,
                    "このタグを追加",
                    tint = if (input.isBlank()) colors.outline else colors.onBackground,
                )
            }
        }
        val typed = input.trim().trimStart('#', '＃')
        val rest = suggestions.filter { it !in tags && it.contains(typed, ignoreCase = true) }.take(8)
        if (rest.isNotEmpty()) {
            FlowRow {
                rest.forEach { tag -> TagText(tag, selected = false) { onAdd(tag); input = "" } }
            }
        }
    }
}

internal fun timeAgo(millis: Long): String {
    val minutes = (Clock.System.now().toEpochMilliseconds() - millis) / 60_000
    val days = minutes / (60 * 24)
    return when {
        minutes < 1 -> "たった今"
        minutes < 60 -> "${minutes}分前"
        days < 1 -> "${minutes / 60}時間前"
        days < 31 -> "${days}日前"
        days < 365 -> "${days / 30}か月前"
        else -> "${days / 365}年前"
    }
}

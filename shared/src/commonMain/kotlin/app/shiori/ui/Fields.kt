package app.shiori.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shiori.model.Folder
import app.shiori.model.FolderTree
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first

/** 枠のない入力欄。薄い面の上に文字だけを置く */
@Composable
fun PlainField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    singleLine: Boolean = false,
    filled: Boolean = true,
    container: Color = MaterialTheme.colorScheme.surface,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        textStyle = textStyle.copy(color = colors.onSurface),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        cursorBrush = SolidColor(colors.onSurface),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { field ->
            Box(
                if (filled) {
                    Modifier.background(container, RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 11.dp)
                } else {
                    Modifier
                },
            ) {
                if (value.isEmpty()) Text(placeholder, style = textStyle, color = colors.onSurfaceVariant)
                field()
            }
        },
    )
}

/**
 * 入力が止まるたびに自動で保存する欄。画面を閉じたときも保存する
 * @param onSave 書き換える前の内容と、新しい内容
 */
@Composable
fun AutoSaveField(
    key: String,
    value: String,
    onSave: (before: String, after: String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    filled: Boolean = true,
    container: Color = MaterialTheme.colorScheme.surface,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
) {
    var text by remember(key) { mutableStateOf(value) }
    var saved by remember(key) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    val save by rememberUpdatedState(onSave)

    fun flush() {
        if (text != saved) {
            val before = saved
            saved = text
            save(before, text)
        }
    }
    // 入力中でなければ、ページ情報の取得などで変わった値を反映する
    LaunchedEffect(value, focused) {
        if (!focused && text == saved) {
            text = value
            saved = value
        }
    }
    // キーボードを閉じたら入力を終えたとみなす。入力中に届いた文がここで見えるようになる
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        snapshotFlow { keyboard.getBottom(density) > 0 }.dropWhile { !it }.first { !it }
        focus.clearFocus()
    }
    LaunchedEffect(text) {
        delay(400)
        flush()
    }
    DisposableEffect(key) { onDispose { flush() } }

    PlainField(
        value = text,
        onChange = { text = it },
        placeholder = placeholder,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        textStyle = textStyle,
        filled = filled,
        container = container,
        minLines = minLines,
        maxLines = maxLines,
    )
}

/** 栞を並べてフォルダを選ぶ。選んだ栞は高く飛び出す。中にフォルダのある栞を選ぶと、続けて中から選べる */
@Composable
fun FolderPicker(
    folders: List<Folder>,
    selectedId: String?,
    modifier: Modifier = Modifier,
    edge: Dp = 20.dp,
    onSelect: (String?) -> Unit,
) {
    val tree = remember(folders) { FolderTree(folders) }
    var level by remember { mutableStateOf(tree.levelOf(selectedId)) }
    LaunchedEffect(selectedId, tree) { level = tree.levelOf(selectedId) }
    AnimatedContent(
        level,
        modifier.clipToBounds(),
        transitionSpec = { slideInVertically { it } togetherWith slideOutVertically { it } },
    ) { shown ->
        val here = tree.find(shown)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).height(78.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (here == null) {
                PickerSlip("未整理", null, selectedId == null) { onSelect(null) }
            } else {
                Box(
                    Modifier.size(44.dp, 52.dp).clickable(role = Role.Button) { level = here.parentId },
                    contentAlignment = Alignment.Center,
                ) { Icon(ShioriIcons.Back, "1つ外側へ戻る", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface) }
            }
            (listOfNotNull(here) + tree.childrenOf(here?.id)).forEach { folder ->
                PickerSlip(
                    folder.name, folder.colorIndex, selectedId == folder.id,
                    isStacked = folder != here && tree.hasChildren(folder.id),
                ) {
                    // すでに選んであるものをもう一度押したときも、中を開く
                    if (folder.id == selectedId) level = tree.levelOf(folder.id) else onSelect(folder.id)
                }
            }
        }
    }
}

@Composable
private fun PickerSlip(
    name: String,
    colorIndex: Int?,
    selected: Boolean,
    isStacked: Boolean = false,
    onClick: () -> Unit,
) {
    val height by animateDpAsState(if (selected) 72.dp else 52.dp)
    val color = colorIndex?.let(::folderColor) ?: MaterialTheme.colorScheme.surfaceVariant
    Box(
        Modifier.height(height).widthIn(min = 68.dp, max = 140.dp)
            .then(if (isStacked) Modifier.stackedSlip(color) else Modifier)
            .clip(remember { SlipShape() })
            .background(color)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(start = 12.dp, end = 12.dp, top = 22.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            name,
            style = MaterialTheme.typography.labelMedium,
            color = if (colorIndex == null) MaterialTheme.colorScheme.onSurface else contentOn(color),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

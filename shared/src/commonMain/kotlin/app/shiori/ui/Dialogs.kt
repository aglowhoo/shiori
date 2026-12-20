package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shiori.data.extractUrl
import app.shiori.model.Folder

/**
 * @param place 追加したブックマークが入る場所の名前
 * @param isSaved このURLのページを、もう保存してあるか
 */
@Composable
fun AddUrlDialog(place: String, isSaved: (String) -> Boolean, onAdd: (String) -> Boolean, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val clipboard = rememberCopiedText()
    var copiedUrl by remember { mutableStateOf<String?>(null) }
    // コピーした文章はあるが、URLかどうかは読むまで分からない
    var canPaste by remember { mutableStateOf(false) }

    fun submit() {
        if (onAdd(text)) onDismiss() else invalid = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("URLを追加", style = MaterialTheme.typography.headlineSmall) },
        text = {
            // 画面が前に出るまでは、クリップボードを読めない。ほかのアプリでコピーして戻ったときも調べ直す
            val isFocused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(isFocused) {
                if (!isFocused) return@LaunchedEffect
                val hasUrl = clipboard.hasUrl()
                copiedUrl = if (hasUrl == true) clipboard.read()?.let(::extractUrl) else null
                canPaste = hasUrl == null
                // コピーしたURLを出すときは、キーボードで隠さない
                if (copiedUrl == null) focus.requestFocus()
            }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("${place}に入ります", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; invalid = false },
                    placeholder = { Text("https://") },
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text("URLとして読み取れません。「example.com/page」のように入力してください。") }
                    } else null,
                    trailingIcon = if (canPaste && text.isEmpty()) {
                        { TextButton({ text = clipboard.read().orEmpty().trim() }) { Text("貼り付け") } }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                copiedUrl?.let { url -> CopiedUrl(url, isSaved(url)) { if (onAdd(url)) onDismiss() } }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = text.isNotBlank()) { Text("追加") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } },
    )
}

/** コピーしてあるURL。押すだけで追加できる */
@Composable
private fun CopiedUrl(url: String, isSaved: Boolean, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceVariant)
            .clickable(enabled = !isSaved, role = Role.Button, onClick = onAdd)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (isSaved) "コピーしたURLは保存済みです" else "コピーしたURLを追加",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurface,
            )
            Text(
                url.substringAfter("://"),
                Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(if (isSaved) ShioriIcons.Check else ShioriIcons.Plus, null, Modifier.size(20.dp), tint = colors.onSurface)
    }
}

/**
 * @param folder nullなら新規作成
 * @param places 作る場所の候補（フォルダのIDと名前）。2つ以上あるときだけ選ばせる
 * @param contentsGoTo 削除したときに中身が移る先の名前
 */
@Composable
fun FolderDialog(
    folder: Folder?,
    defaultColor: Int,
    places: List<Pair<String?, String>>,
    contentsGoTo: String,
    onSave: (name: String, colorIndex: Int, parentId: String?) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(folder?.name.orEmpty()) }
    var color by rememberSaveable { mutableIntStateOf(folder?.colorIndex ?: defaultColor) }
    var place by rememberSaveable { mutableStateOf(places.first().first) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (folder == null) focus.requestFocus() }

    if (confirmDelete && folder != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("${folder.name}を削除しますか？", style = MaterialTheme.typography.headlineSmall) },
            text = { Text("中身は消えず、${contentsGoTo}に戻ります。", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(
                    onClick = { onDelete(); onDismiss() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("フォルダを削除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("キャンセル") } },
        )
        return
    }

    fun submit() {
        if (name.isBlank()) return
        onSave(name, color, place)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (folder == null) "新しいフォルダ" else "フォルダを編集", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("名前") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    maxItemsInEachRow = 4,
                ) {
                    FolderColors.forEachIndexed { index, swatch ->
                        Box(
                            Modifier.size(50.dp, 54.dp)
                                .clip(remember { SlipShape() })
                                .background(swatch)
                                .clickable(role = Role.RadioButton) { color = index }
                                .semantics {
                                    contentDescription = FolderColorNames[index]
                                    selected = index == color
                                }
                                .padding(top = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (index == color) {
                                Icon(ShioriIcons.Check, null, Modifier.size(22.dp), tint = contentOn(swatch))
                            }
                        }
                    }
                }
                if (folder == null && places.size > 1) {
                    Column {
                        Text("作る場所", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        places.forEach { (id, label) ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .selectable(id == place, role = Role.RadioButton) { place = id }
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = id == place, onClick = null)
                                Text(if (id == null) label else "${label}の中", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("フォルダを削除") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = name.isNotBlank()) { Text(if (folder == null) "作成" else "保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } },
    )
}

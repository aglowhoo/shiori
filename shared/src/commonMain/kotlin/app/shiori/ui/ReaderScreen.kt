package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.model.Article
import app.shiori.model.ArticleBlock
import app.shiori.model.Bookmark
import app.shiori.model.RichText
import coil3.compose.AsyncImage
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/** 端末に保存した本文を読む画面。通信がなくても、元のページがなくなっていても読める */
@Composable
fun ReaderScreen(vm: ShioriViewModel, state: HomeState, bookmark: Bookmark, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val openPage = rememberOpenPage()
    val scope = rememberCoroutineScope()
    var edition by remember { mutableStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    val article by produceState<Article?>(null, bookmark.id, edition) { value = vm.article(bookmark) }

    val list = article?.let { saved -> remember(saved) { LazyListState(saved.position, saved.offset) } }
    if (list != null) RememberPosition(list) { index, offset -> vm.setReadingPosition(bookmark.id, index, offset) }

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(ShioriIcons.Back, "戻る", tint = colors.onBackground) }
            Spacer(Modifier.weight(1f))
            IconButton({ openPage(bookmark.url) }) { Icon(ShioriIcons.OpenPage, "元のページを開く", tint = colors.onBackground) }
        }
        val saved = article
        if (saved == null || list == null) {
            // 長い作品は開くのに時間がかかるので、題名を先に出しておく
            Column(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Title(bookmark, savedAt = null)
            }
            return@Column
        }
        ProgressLine(list)
        SelectionContainer(Modifier.weight(1f)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(bottom = 40.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item { Title(bookmark, saved.savedAt) }
                itemsIndexed(saved.blocks, contentType = { _, block -> block::class }) { _, block -> Block(block, openPage) }
                item {
                    Footer(
                        isSaving = bookmark.id in state.savingArticles,
                        notice = notice,
                        onOpen = { openPage(bookmark.url) },
                        onRefresh = {
                            notice = null
                            scope.launch {
                                notice = vm.saveArticle(bookmark) ?: "新しい内容に取り直しました"
                                edition++
                            }
                        },
                        onDelete = { vm.deleteArticle(bookmark.id); onBack() },
                    )
                }
            }
        }
    }
}

/** 読んでいるところを覚えておき、次に開いたときに続きから読めるようにする */
@OptIn(FlowPreview::class)
@Composable
private fun RememberPosition(list: LazyListState, onSave: (index: Int, offset: Int) -> Unit) {
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
            .debounce(600)
            .collect { (index, offset) -> onSave(index, offset) }
    }
    DisposableEffect(list) {
        onDispose { onSave(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
    }
}

/** どこまで読んだかを示す細い線 */
@Composable
private fun ProgressLine(list: LazyListState) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(2.dp).drawBehind {
            val layout = list.layoutInfo
            val total = layout.totalItemsCount
            val last = layout.visibleItemsInfo.lastOrNull() ?: return@drawBehind
            // 最後に見えている段落のうち、画面に出ている分まで数える
            val shown = if (last.size == 0) 1f else ((layout.viewportEndOffset - last.offset).toFloat() / last.size).coerceIn(0f, 1f)
            val read = if (list.canScrollForward) (last.index + shown) / total else 1f
            drawRect(colors.outlineVariant)
            drawRect(colors.onSurfaceVariant, size = Size(size.width * read, size.height))
        },
    )
}

private fun Modifier.column() = widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 22.dp)

@Composable
private fun Title(bookmark: Bookmark, savedAt: Long?) = Column(Modifier.column().padding(top = 22.dp, bottom = 14.dp)) {
    Text(bookmark.displayTitle, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
    Text(
        bookmark.displaySite + savedAt?.let { "  ${timeAgo(it)}の内容" }.orEmpty(),
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Block(block: ArticleBlock, openPage: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    when (block) {
        is ArticleBlock.Words -> Words(block, openPage)
        is ArticleBlock.Code -> Box(
            Modifier.column().padding(vertical = 10.dp).clip(RoundedCornerShape(8.dp)).background(colors.surface)
                .horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(block.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp, color = colors.onSurface, softWrap = false)
        }
        is ArticleBlock.Picture -> Picture(block)
        is ArticleBlock.Table -> Table(block, openPage)
        ArticleBlock.Rule -> HorizontalDivider(Modifier.column().padding(vertical = 22.dp), color = colors.outlineVariant)
    }
}

private val FullLines = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

@Composable
private fun Words(block: ArticleBlock.Words, openPage: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val style = when {
        block.isCaption -> type.bodySmall
        block.level in 1..2 -> type.titleMedium.copy(fontSize = 20.sp, lineHeight = 30.sp)
        block.level == 3 -> type.titleMedium.copy(fontSize = 18.sp, lineHeight = 28.sp)
        block.level >= 4 -> type.titleMedium
        else -> type.bodyLarge.copy(lineHeight = 30.sp)
    }
    val above = when {
        block.isTight -> 0.dp
        block.level in 1..2 -> 28.dp
        block.level >= 3 -> 20.dp
        block.isCaption -> 0.dp
        block.indent > 0 -> 1.dp
        else -> 6.dp
    }
    val below = if (block.level > 0) 2.dp else if (block.indent > 0) 1.dp else 6.dp
    Row(
        Modifier.column().padding(top = above, bottom = if (block.isTight) 0.dp else below)
            .padding(start = (18 * (block.indent - 1).coerceAtLeast(0)).dp)
            .then(
                if (!block.isQuote) Modifier else Modifier.drawBehind {
                    drawRect(colors.outline, Offset.Zero, Size(3.dp.toPx(), size.height))
                }.padding(start = 16.dp),
            ),
    ) {
        // 2つ目以降の段落には印が付かないが、文章の左端はそろえる
        if (block.indent > 0) {
            Text(block.marker.orEmpty(), Modifier.widthIn(min = 22.dp).padding(end = 6.dp), style = style.copy(lineHeightStyle = FullLines), color = colors.onSurfaceVariant)
        }
        Text(
            block.text.styled(openPage),
            Modifier.weight(1f),
            // 改行だけで続く段落でも行間が変わらないよう、最初と最後の行の高さを削らない
            style = style.copy(lineHeightStyle = FullLines, lineBreak = if (block.level > 0) LineBreak.Heading else LineBreak.Paragraph),
            color = if (block.isCaption || block.isQuote) colors.onSurfaceVariant else colors.onBackground,
        )
    }
}

/** @param inTable 表のマスの中に、左に寄せて置く */
@Composable
private fun Picture(picture: ArticleBlock.Picture, inTable: Boolean = false) {
    // 保存できていなければ、つながっているときに限って元の場所から読む
    var failed by remember(picture) { mutableStateOf(false) }
    if (failed) return
    val (w, h) = picture.width to picture.height
    val isSized = w != null && h != null
    val wide = when {
        inTable -> Modifier.width(w?.dp ?: MostCellWidth)
        isSized -> Modifier.widthIn(max = w.dp).fillMaxWidth()
        else -> Modifier.fillMaxWidth()
    }
    Box(if (inTable) Modifier.padding(vertical = 4.dp) else Modifier.column().padding(vertical = 12.dp), Alignment.Center) {
        AsyncImage(
            model = picture.file ?: picture.url,
            contentDescription = picture.alt.ifEmpty { null },
            modifier = wide.then(if (isSized) Modifier.aspectRatio(w.toFloat() / h) else Modifier).clip(RoundedCornerShape(6.dp)),
            contentScale = ContentScale.FillWidth,
            onError = { failed = true },
        )
    }
}

private val MostCellWidth = 240.dp

/** 列の幅を中身に合わせ、入りきらなければ横に送る */
@Composable
private fun Table(table: ArticleBlock.Table, openPage: (String) -> Unit) = BoxWithConstraints(Modifier.column().padding(vertical = 12.dp)) {
    val room = constraints.maxWidth
    val columns = table.rows.maxOf { it.size }
    // 見出しや画像だけの行は、1マスで幅いっぱいに使う
    val rows = table.rows.map { row -> if (row.size == 1) row else List(columns) { row.getOrNull(it).orEmpty() } }
    Layout(
        content = {
            rows.forEachIndexed { y, row -> row.forEach { Cell(it, isHeader = y == 0 && table.hasHeader, openPage) } }
            rows.forEach { _ -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
        },
        Modifier.horizontalScroll(rememberScrollState()),
    ) { contents, _ ->
        val lines = contents.takeLast(rows.size)
        val rest = contents.iterator()
        val cells = rows.map { row -> row.map { rest.next() } }
        val (whole, split) = cells.partition { it.size == 1 }
        val widths = IntArray(columns) { x ->
            split.maxOf { it[x].maxIntrinsicWidth(Constraints.Infinity) }.coerceAtMost(MostCellWidth.roundToPx())
        }
        val wanted = whole.maxOfOrNull { it.single().maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val width = maxOf(widths.sum(), minOf(wanted, room))
        widths[columns - 1] += width - widths.sum()

        val placed = cells.map { row ->
            row.mapIndexed { x, cell -> cell.measure(Constraints.fixedWidth(if (row.size == 1) width else widths[x])) }
        }
        val ruled = lines.map { it.measure(Constraints.fixedWidth(width)) }
        val heights = placed.map { row -> row.maxOf { it.height } }
        layout(width, heights.sum()) {
            var top = 0
            placed.forEachIndexed { y, row ->
                var left = 0
                row.forEachIndexed { x, cell ->
                    cell.placeRelative(left, top)
                    left += widths[x]
                }
                top += heights[y]
                ruled[y].placeRelative(0, top - ruled[y].height)
            }
        }
    }
}

@Composable
private fun Cell(parts: List<ArticleBlock>, isHeader: Boolean, openPage: (String) -> Unit) =
    Column(Modifier.padding(end = 18.dp, top = 8.dp, bottom = 9.dp)) {
        for (part in parts) {
            if (part is ArticleBlock.Picture) Picture(part, inTable = true)
            if (part is ArticleBlock.Words) Text(
                part.text.styled(openPage),
                style = if (isHeader) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }

@Composable
private fun Footer(
    isSaving: Boolean,
    notice: String?,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) = Column(Modifier.column().padding(top = 36.dp)) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outlineVariant)
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onOpen) { Text("元のページを開く") }
        TextButton(onRefresh, enabled = !isSaving) { Text(if (isSaving) "取り直しています" else "本文を取り直す") }
        TextButton(onDelete, enabled = !isSaving) { Text("保存した本文を消す") }
    }
    if (notice != null) Text(notice, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun RichText.styled(openPage: (String) -> Unit): AnnotatedString {
    val codeGround = MaterialTheme.colorScheme.surface
    return remember(this, codeGround, openPage) {
        buildAnnotatedString {
            append(text)
            for (mark in marks) {
                when (mark.kind) {
                    RichText.Kind.Bold -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), mark.start, mark.end)
                    RichText.Kind.Italic -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), mark.start, mark.end)
                    RichText.Kind.Code -> addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeGround), mark.start, mark.end)
                    RichText.Kind.Link -> addLink(
                        LinkAnnotation.Clickable(mark.link, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { openPage(mark.link) },
                        mark.start, mark.end,
                    )
                }
            }
        }
    }
}

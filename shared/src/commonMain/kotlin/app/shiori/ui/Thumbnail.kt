package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shiori.model.Bookmark
import app.shiori.model.CardStyle
import app.shiori.model.coverColor
import app.shiori.model.hostOf
import coil3.compose.AsyncImage

const val UNIFORM_RATIO = 16f / 9f

fun Bookmark.tileRatio(style: CardStyle): Float = when (style) {
    CardStyle.Natural -> frameRatio
    CardStyle.Uniform, CardStyle.Headline -> UNIFORM_RATIO
}

/** 枠の縦横比。極端に細長い画像は途中で切る */
val Bookmark.frameRatio: Float
    get() = if (imageUrl == null) 1.6f else (imageRatio ?: 1.7f).coerceIn(0.8f, 1.95f)

/** ページの画像。画像がないか読み込めなければ、題名の表紙を描く */
@Composable
fun Thumbnail(
    bookmark: Bookmark,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
    onRatio: ((Float) -> Unit)? = null,
) {
    var failed by remember(bookmark.imageUrl) { mutableStateOf(false) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (bookmark.imageUrl != null && !failed) {
            AsyncImage(
                model = bookmark.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { failed = true },
                onSuccess = { success ->
                    val image = success.result.image
                    if (bookmark.imageRatio == null && image.width > 0 && image.height > 0) {
                        onRatio?.invoke(image.width.toFloat() / image.height)
                    }
                },
            )
        } else {
            TitleCover(bookmark, titleStyle)
        }
    }
}

/** 画像の代わりに描く表紙。サイトの色の地に、題名とサイトの名前を置く */
@Composable
private fun TitleCover(bookmark: Bookmark, titleStyle: TextStyle) {
    val paper = remember(bookmark.siteColor, bookmark.url) { Color(coverColor(bookmark)) }
    val soft = lerp(paper, Color.White, 0.78f)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(paper).drawBehind {
            // 右下の角だけ明るくして、左上の切り落としと向かい合わせにする
            val side = size.minDimension * 0.55f
            val corner = Path().apply {
                moveTo(size.width, size.height - side)
                lineTo(size.width, size.height)
                lineTo(size.width - side, size.height)
                close()
            }
            drawPath(corner, lerp(paper, Color.White, 0.09f))
        },
    ) {
        if (maxWidth < 96.dp) {
            // 題名が入らない大きさでは、サイトの印だけにする
            SiteMark(bookmark, 28.dp, soft, MaterialTheme.typography.titleLarge, Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }
        val lines = if (maxHeight < 160.dp) 2 else 3
        // 題名が取れるまでは、URLの代わりにサイトの名前を見せる
        val title = bookmark.title.ifBlank { bookmark.displaySite }
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                title,
                style = titleStyle,
                color = Color.White,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                SiteMark(bookmark, 14.dp, soft, MaterialTheme.typography.labelSmall, Modifier.padding(end = 6.dp))
                Text(
                    hostOf(bookmark.url),
                    style = MaterialTheme.typography.labelSmall,
                    color = soft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** サイトのアイコン。なければ名前の頭文字 */
@Composable
private fun SiteMark(bookmark: Bookmark, size: Dp, color: Color, letterStyle: TextStyle, modifier: Modifier) {
    var missing by remember(bookmark.iconUrl) { mutableStateOf(bookmark.iconUrl == null) }
    Box(modifier) {
        if (missing) {
            Text(bookmark.displaySite.take(1).uppercase(), style = letterStyle, color = color)
        } else {
            AsyncImage(
                model = bookmark.iconUrl,
                contentDescription = null,
                modifier = Modifier.size(size).clip(RoundedCornerShape(size / 5)),
                onError = { missing = true },
            )
        }
    }
}

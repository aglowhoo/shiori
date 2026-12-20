package app.shiori.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 紙の栞の形。上の角を落とした短冊に、紐を通す穴が開いている */
class SlipShape(
    private val cut: Dp = 11.dp,
    private val hole: Dp = 3.5.dp,
    private val holeTop: Dp = 7.dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = with(density) { cut.toPx() }.coerceAtMost(size.width / 2).coerceAtMost(size.height)
        val r = with(density) { hole.toPx() }
        val top = with(density) { holeTop.toPx() }
        val slip = Path().apply {
            moveTo(c, 0f)
            lineTo(size.width - c, 0f)
            lineTo(size.width, c)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            lineTo(0f, c)
            close()
        }
        val holePath = Path().apply { addOval(Rect(Offset(size.width / 2, top + r), r)) }
        return Outline.Generic(Path.combine(PathOperation.Difference, slip, holePath))
    }
}

/** もう1枚の栞を後ろに重ねて、中にフォルダがあることを示す */
fun Modifier.stackedSlip(color: Color): Modifier = drawBehind {
    val back = SlipShape().createOutline(size, layoutDirection, this)
    translate(left = 5.dp.toPx(), top = -5.dp.toPx()) { drawOutline(back, lerp(color, Color.Black, 0.4f)) }
}

/** 一覧のブックマークの形。棚の栞と同じく左上の角を落とし、空いたところに開くマークを置く */
class CutCornerCover(private val cut: Dp = 44.dp, private val radius: Dp = 6.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = with(density) { cut.toPx() }.coerceAtMost(size.minDimension)
        val r = with(density) { radius.toPx() }
        return Outline.Generic(
            Path().apply {
                moveTo(c.coerceAtLeast(r), 0f)
                lineTo(size.width - r, 0f)
                quadraticTo(size.width, 0f, size.width, r)
                lineTo(size.width, size.height - r)
                quadraticTo(size.width, size.height, size.width - r, size.height)
                lineTo(r, size.height)
                quadraticTo(0f, size.height, 0f, size.height - r)
                lineTo(0f, c.coerceAtLeast(r))
                // 角を落としていないときは、ほかの角と同じ丸みにする
                if (c < r) quadraticTo(0f, 0f, r, 0f)
                close()
            },
        )
    }
}

/** [CutCornerCover] で落とした角の三角 */
val CutOffCorner = GenericShape { size, _ ->
    lineTo(size.width, 0f)
    lineTo(0f, size.height)
}

/**
 * 栞の穴に通した赤い紐。平たい紐を穴に通して帯で束ね、2本の端を上に出して「今ここ」を示す。形はアプリのアイコンと同じ。
 * @param progress 0で隠れ、1で伸びきる。1の前後で弾む間は、端が左右に揺れる
 */
fun Modifier.threadedCord(progress: () -> Float): Modifier = drawWithContent {
    drawContent()
    val p = progress()
    if (p <= 0.01f) return@drawWithContent
    // 全体を同じ割合で縮める。縦だけ縮めると、消える間際に平たい線が穴に残って見える
    val unit = p.coerceAtMost(1.06f) * 1.dp.toPx()
    val sway = (p - 1f) * p.coerceAtMost(1f)

    // 穴の中心を原点に、上を正として描く（単位はdp）
    val origin = Offset(size.width / 2, 10.5.dp.toPx())
    fun at(x: Float, up: Float) = Offset(origin.x + x * unit, origin.y - up * unit)
    fun block(half: Float, bottom: Float, top: Float) = Rect(at(-half, top), at(half, bottom))

    /** 帯から上に出る端。[degrees] だけ帯を支点に傾く。先は斜めに切り落としてある */
    fun tail(lean: Float, top: Float, slant: Float, degrees: Float, half: Float = CORD_HALF) = Path().apply {
        val angle = degrees * PI.toFloat() / 180f
        fun turned(x: Float, up: Float): Offset {
            val rise = up - CORD_FORK
            return at(x * cos(angle) + rise * sin(angle), CORD_FORK + rise * cos(angle) - x * sin(angle))
        }
        listOf(
            turned(-half, CORD_FORK), turned(half, CORD_FORK),
            turned(lean + half, top - slant), turned(lean - half, top + slant),
        ).forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
        close()
    }

    // 奥の端は、手前の端のまわりだけ切り欠いて重なりを見せる
    val back = tail(lean = -5.6f, top = 32f, slant = -0.7f, degrees = sway * 65f)
    val around = tail(lean = 4.4f, top = 29.5f, slant = 0.7f, degrees = sway * 45f, half = CORD_HALF + 1f)
    drawPath(Path.combine(PathOperation.Difference, back, around), KurenaiShade)
    drawPath(tail(lean = 4.4f, top = 29.5f, slant = 0.7f, degrees = sway * 45f), Kurenai)

    val through = block(CORD_HALF, bottom = -0.6f, top = 7.9f)
    drawRect(Kurenai, through.topLeft, through.size)
    // 帯は栞の上の縁にまたがる
    val band = block(CORD_HALF + 1.1f, bottom = 8.9f, top = 13.7f)
    drawRoundRect(Kurenai, band.topLeft, band.size, CornerRadius(1.1f * unit))
}

/** 紐の幅の半分と、帯のすぐ上で2本に分かれる高さ（dp） */
private const val CORD_HALF = 2f
private const val CORD_FORK = 14.7f

/** ページの上端から垂れるリボン。色で入っているフォルダを示す */
@Composable
fun Ribbon(color: Color, modifier: Modifier = Modifier, width: Dp = 14.dp, length: Dp = 34.dp) {
    Box(
        modifier.size(width, length).drawBehind {
            val ribbon = Path().apply {
                moveTo(0f, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(size.width / 2, size.height - size.width * 0.45f)
                lineTo(0f, size.height)
                close()
            }
            drawPath(ribbon, color)
        },
    )
}

package app.shiori.model

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

// 色は 0xAARRGGBB の整数で扱う。データベースに入れるため、UIの色の型は使わない

/** 色相(0〜360)・彩度・明度(どちらも0〜1) */
internal data class Hsl(val hue: Float, val saturation: Float, val lightness: Float)

internal fun hslOf(argb: Int): Hsl {
    val r = (argb shr 16 and 0xFF) / 255f
    val g = (argb shr 8 and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val l = (max + min) / 2
    if (d == 0f) return Hsl(0f, 0f, l)
    val hue = when (max) {
        r -> (g - b) / d
        g -> (b - r) / d + 2
        else -> (r - g) / d + 4
    } * 60
    return Hsl((hue + 360) % 360, d / (1 - abs(2 * l - 1)), l)
}

internal fun Hsl.toArgb(): Int {
    val a = saturation * minOf(lightness, 1 - lightness)
    fun channel(n: Int): Int {
        val k = (n + hue / 30) % 12
        return ((lightness - a * maxOf(-1f, minOf(k - 3, 9 - k, 1f))) * 255).roundToInt()
    }
    return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
}

/** 白・黒・灰色ではなく、そのサイトらしさが出る色か */
internal fun isColorful(argb: Int): Boolean = with(hslOf(argb)) { saturation >= 0.15f && lightness in 0.1f..0.88f }

/** 絵の中で一番目立つ色。ほとんど白黒なら null */
internal fun dominantColor(pixels: IntArray): Int? {
    val weight = FloatArray(HUES)
    val sum = Array(HUES) { FloatArray(3) }
    var visible = 0
    var colorful = 0
    for (p in pixels) {
        if (p ushr 24 < 128) continue
        visible++
        if (!isColorful(p)) continue
        colorful++
        val hsl = hslOf(p)
        val bin = (hsl.hue / 360 * HUES).toInt().coerceAtMost(HUES - 1)
        weight[bin] += hsl.saturation
        sum[bin][0] += hsl.saturation * (p shr 16 and 0xFF)
        sum[bin][1] += hsl.saturation * (p shr 8 and 0xFF)
        sum[bin][2] += hsl.saturation * (p and 0xFF)
    }
    if (colorful == 0 || colorful < visible * 0.04f) return null
    val top = weight.indices.maxBy { weight[it] }
    val (r, g, b) = sum[top].map { (it / weight[top]).roundToInt() }
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private const val HUES = 18

/**
 * 題名の表紙の色。サイトの色の色味だけを使い、白い文字が読めてフォルダの栞より目立たない濃さに整える。
 * サイトの色が分からなければ、サイトごとにいつも同じ色になるよう決める。
 */
fun coverColor(bookmark: Bookmark): Int {
    val site = bookmark.siteColor ?: CALM[hostOf(bookmark.url).hashCode().mod(CALM.size)]
    var hsl = with(hslOf(site)) { copy(saturation = saturation.coerceAtMost(0.5f), lightness = lightness.coerceIn(0.24f, 0.4f)) }
    // 同じ明度でも黄や緑は明るく見えるので、文字が読めるところまで暗くする
    while (contrastWithWhite(hsl.toArgb()) < 5.5f) hsl = hsl.copy(lightness = hsl.lightness - 0.01f)
    return hsl.toArgb()
}

internal fun contrastWithWhite(argb: Int): Float {
    fun linear(shift: Int): Float {
        val c = (argb shr shift and 0xFF) / 255f
        return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    return 1.05f / (0.2126f * linear(16) + 0.7152f * linear(8) + 0.0722f * linear(0) + 0.05f)
}

private val CALM = listOf(0xFF2F6F73, 0xFF5A5589, 0xFF44678C, 0xFF6E5A46, 0xFF566B45, 0xFF77516A).map { it.toInt() }

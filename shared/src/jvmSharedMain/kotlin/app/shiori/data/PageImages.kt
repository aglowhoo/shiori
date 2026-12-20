package app.shiori.data

import app.shiori.model.isColorful
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** 画像の中身を読む処理。AndroidとデスクトップでAPIが違う */
internal expect object ImageReader {
    /** 幅と高さ。先頭の一部だけでも分かる形式が多い */
    fun size(bytes: ByteArray): Pair<Int, Int>?

    /** 小さく縮めた絵の画素（ARGB） */
    fun pixels(bytes: ByteArray): IntArray?

    /** 幅を [maxWidth] 以下に縮めて、軽い形式で保存し直す。できなければ null */
    fun shrink(bytes: ByteArray, maxWidth: Int): ByteArray?
}

/** 本文の中で見つけた画像。大きさがHTMLに書かれていなければ null */
internal data class ImageCandidate(val url: String, val size: Pair<Int, Int>?)

/** サムネイルに使えそうな本文の画像を、ページに出てくる順に返す */
internal fun Document.imageCandidates(): List<ImageCandidate> {
    val content = select("article, main, [role=main]").firstOrNull { it.selectFirst("img") != null } ?: body()
    return content.select("img")
        .filter { img -> img.parents().none { it.normalName() in SIDE_PARTS } && !NOT_CONTENT.containsMatchIn(img.hints()) }
        .mapNotNull { img ->
            val url = img.pictureUrl() ?: return@mapNotNull null
            val size = img.number("width")?.let { w -> img.number("height")?.let { h -> w to h } }
            ImageCandidate(url, size).takeIf { size == null || isCoverSize(size) }
        }
        .distinctBy { it.url }
}

/** 小さな飾りや、細長い広告・見出し画像を除く */
internal fun isCoverSize(size: Pair<Int, Int>): Boolean {
    val (w, h) = size
    return w >= 200 && h >= 120 && w.toFloat() / h in 0.45f..2.6f
}

/** ページが名乗っているテーマカラー。白黒なら使わない */
internal fun Document.themeColor(): Int? =
    select("meta[name=theme-color], meta[name=msapplication-TileColor]")
        .firstNotNullOfOrNull { meta -> parseCssColor(meta.attr("content"))?.takeIf(::isColorful) }

internal fun parseCssColor(text: String): Int? {
    val value = text.trim().lowercase()
    val hex = value.removePrefix("#")
    if (hex.matches(Regex("[0-9a-f]+"))) {
        val rgb = when (hex.length) {
            3, 4 -> hex.take(3).map { "$it$it" }.joinToString("")
            6, 8 -> hex.take(6)
            else -> return null
        }
        return (0xFF shl 24) or rgb.toInt(16)
    }
    val (r, g, b) = Regex("""rgba?\(\s*(\d{1,3})[\s,]+(\d{1,3})[\s,]+(\d{1,3})""").find(value)?.destructured ?: return null
    return (0xFF shl 24) or (r.toInt().coerceAtMost(255) shl 16) or (g.toInt().coerceAtMost(255) shl 8) or b.toInt().coerceAtMost(255)
}

private val SIDE_PARTS = setOf("nav", "footer", "aside", "noscript")

private val NOT_CONTENT = Regex(
    """(?<![a-z])(logo|icon|avatar|sprite|banner|ads?|advert\w*|pixel|spacer|blank|emoji|badge|button|btn|author|profile|loading|placeholder)s?(?![a-z])""",
    RegexOption.IGNORE_CASE,
)

private fun Element.hints() = listOf("class", "id", "src", "data-src", "alt").joinToString(" ") { attr(it) }

/** あとから読み込む作りのページでは、src に仮の画像が入っている */
private fun Element.pictureUrl(): String? =
    listOf("data-src", "data-original", "data-lazy-src", "src").firstNotNullOfOrNull { name ->
        absUrl(name).takeIf { it.startsWith("http") && !Regex("""\.(svg|gif)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    }

private fun Element.number(name: String): Int? = attr(name).removeSuffix("px").toIntOrNull()

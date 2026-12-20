package app.shiori.data

import net.dankito.readability4j.Readability4J
import org.jsoup.Jsoup
import org.jsoup.internal.StringUtil
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** これより短く画像もなければ、本文とはみなさない（ログインを求めるだけのページなど） */
private const val MIN_TEXT = 100

/**
 * ページから本文だけを取り出す。見つからなければ null。
 * 保存しておくものなので、見た目の指定やスクリプトは残さず、文章の構造・リンク・画像だけにする。
 */
internal fun Document.extractArticle(): Element? {
    prepare()
    // 抽出の途中で<br>が消え、改行だけで段落を分けたページが1行につながってしまう。印の文字に替えておき、あとで戻す
    select("br").forEach { it.replaceWith(TextNode(BREAK)) }
    val body = Readability4J(location(), this).parse().articleContent ?: return null
    // 抽出の途中で、地の文が「行内に表示するp」に包まれることがある
    body.restoreBreaks()
    body.select("p.readability-styled, p[style*=inline]").forEach { it.tagName("span") }
    body.select("img").forEach { img ->
        val url = img.absUrl("src").ifEmpty { img.attr("src") }
        if (url.startsWith("http") && !url.substringBefore('?').endsWith(".svg", ignoreCase = true)) img.attr("src", url) else img.remove()
    }
    body.select("a").forEach { link ->
        val url = link.absUrl("href").ifEmpty { link.attr("href") }
        // ページの中への移動と、はてなのキーワードのような自動リンクは外す
        if (url.startsWith("http") && '#' !in link.attr("href").take(1)) link.attr("href", url) else link.unwrap()
    }
    body.allElements.forEach { element ->
        element.attributes().asList().map { it.key }.filter { it !in KEPT }.forEach(element::removeAttr)
    }
    // 何も意味しない入れ物を外して、保存する量と開く時間を減らす
    body.select("span").filter { it.attributes().isEmpty }.forEach { it.unwrap() }
    val long = body.text().length >= MIN_TEXT
    return body.takeIf { long || it.selectFirst("img") != null }
}

private const val BREAK = "\uE000"

private fun Element.restoreBreaks() {
    for (element in getElementsContainingOwnText(BREAK)) {
        for (node in element.textNodes()) {
            val lines = node.wholeText.split(BREAK)
            if (lines.size == 1) continue
            lines.forEachIndexed { i, line ->
                if (i > 0) node.before(Element("br"))
                if (line.isNotEmpty()) node.before(TextNode(line))
            }
            node.remove()
        }
    }
}

private val KEPT = setOf("href", "src", "alt", "start", "width", "height")

private fun Document.prepare() {
    // 仮の画像だけを置き、本物をnoscriptに入れているページがある
    select("noscript").forEach { hidden ->
        val before = hidden.previousElementSibling()
        val real = Jsoup.parseBodyFragment(hidden.html().ifBlank { hidden.wholeText() }, location()).selectFirst("img")
        if (real != null && before?.normalName() == "img" && before.realPicture() == null) before.replaceWith(real)
        hidden.remove()
    }
    select("script, style, template, form, button, dialog").remove()
    // 外字や絵文字は文字の代わりなので、説明の文に置き換える
    select("img.gaiji, img.emoji, img[class*=emoji], img[src*=/emoji/]").forEach { it.replaceWith(TextNode(it.attr("alt"))) }
    select("img").forEach { img ->
        val url = img.realPicture()
        if (url == null || img.isTiny()) img.remove() else img.attr("src", url)
    }
    select("a.keyword, a.okeyword").unwrap()
    select("iframe").forEach { frame ->
        val url = frame.absUrl("src").ifEmpty { frame.absUrl("data-src") }
        val video = Regex("""youtube(?:-nocookie)?\.com/embed/([\w-]+)""").find(url)?.groupValues?.get(1)
        if (video == null) frame.remove()
        else frame.replaceWith(Element("p").appendChild(Element("a").attr("href", "https://www.youtube.com/watch?v=$video").text("YouTubeの動画を開く")))
    }
}

/** あとから読み込む作りのページでは、src に仮の画像が入っている */
private fun Element.realPicture(): String? {
    val lazy = listOf("data-src", "data-original", "data-lazy-src").map(::absUrl)
    val fromSet = sequenceOf("srcset", "data-srcset").mapNotNull { largest(attr(it)) }.firstOrNull()
    return (lazy + absUrl("src") + fromSet.orEmpty()).firstOrNull { it.startsWith("http") }
}

private fun Element.largest(srcset: String): String? =
    srcset.split(Regex(""",\s+""")).mapNotNull { option ->
        val parts = option.trim().split(Regex("""\s+"""))
        val url = StringUtil.resolve(baseUri(), parts[0])
        url.takeIf { it.startsWith("http") }?.let { it to (parts.getOrNull(1)?.dropLast(1)?.toFloatOrNull() ?: 1f) }
    }.maxByOrNull { it.second }?.first

/** 計測用の点や、文中の小さな印 */
private fun Element.isTiny(): Boolean =
    listOf("width", "height").any { name -> attr(name).removeSuffix("px").toIntOrNull()?.let { it in 0..32 } == true }

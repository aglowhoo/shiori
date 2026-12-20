package app.shiori.data

import app.shiori.model.Bookmark
import app.shiori.model.hostOf

private val urlPattern = Regex("""https?://[^\s<>"「」『』（）【】、。]+""", RegexOption.IGNORE_CASE)
private val bareDomainPattern = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)*\.[a-z]{2,}([/?#:]\S*)?$""", RegexOption.IGNORE_CASE)

private val trackingParams = setOf("fbclid", "gclid", "yclid", "igshid", "igsh", "mc_cid", "mc_eid")
private val xHosts = setOf("x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com")
private val tweetPath = Regex("""/status(?:es)?/(\d+)""")

/** ツイートのURLなら、その番号 */
fun tweetId(url: String): String? =
    if (hostOf(url) in xHosts) tweetPath.find(url)?.groupValues?.get(1) else null

/** Xの中のページ（ほかのポストや画像など）か */
internal fun isInsideX(url: String): Boolean = hostOf(url).let { it in xHosts || it == "pic.twitter.com" || it == "pic.x.com" }

/** 共有された文章から最初のURLを取り出す */
fun extractUrl(text: String): String? {
    val raw = urlPattern.find(text)?.value ?: return null
    return trimTrailingPunctuation(raw).takeIf { hostOf(it).isNotEmpty() }
}

/** 手入力用。「example.com」のようにhttps://を省いた入力も受け付ける */
fun parseTypedUrl(input: String): String? {
    val text = input.trim()
    return extractUrl(text) ?: if (bareDomainPattern.matches(text)) "https://$text" else null
}

/** 「記事名 https://…」のように共有されたとき、URL以外の部分を仮のタイトルにする */
fun titleHint(subject: String?, text: String): String {
    subject?.trim()?.takeIf { it.isNotEmpty() && extractUrl(it) == null }?.let { return it.take(200) }
    return text.replace(urlPattern, " ").lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?.take(200)
        .orEmpty()
}

/** 同じページかどうかを見分けるためのキー。計測用パラメータやhttp/httpsの違いを無視する */
fun urlKey(url: String): String {
    val host = hostOf(url)
    val afterHost = url.substringAfter("://").dropWhile { it != '/' && it != '?' && it != '#' }
    val fragment = afterHost.substringAfter('#', "")
    val noFragment = afterHost.substringBefore('#')
    val path = noFragment.substringBefore('?').trimEnd('/')
    val isX = host in xHosts
    val query = noFragment.substringAfter('?', "").split('&').filter { param ->
        val name = param.substringBefore('=').lowercase()
        name.isNotEmpty() && !name.startsWith("utm_") && name !in trackingParams &&
            !(isX && (name == "s" || name == "t"))
    }
    return buildString {
        append(if (isX) "x.com" else host)
        append(path)
        if (query.isNotEmpty()) append('?').append(query.joinToString("&"))
        // #/page のような、画面の切り替えに使われるものだけ区別する
        if (fragment.startsWith("/") || fragment.startsWith("!")) append('#').append(fragment)
    }
}

private fun trimTrailingPunctuation(url: String): String {
    var s = url
    while (s.isNotEmpty()) {
        val last = s.last()
        val unbalanced = last == ')' && s.count { it == ')' } > s.count { it == '(' }
        if (last in ".,;:!?'" || unbalanced) s = s.dropLast(1) else break
    }
    return s
}

/** Xのポストは本文をメモに入れてあるので、ページの本文としては保存しない */
val Bookmark.canSaveArticle: Boolean get() = tweetId(url) == null

package app.shiori.data

import app.shiori.model.hostOf
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode

private const val RETRY_MILLIS = 1500L

internal data class Tweet(
    val id: String,
    val name: String,
    val handle: String,
    val text: String,
    /** 本文にある、Xの外へのリンク */
    val links: List<String>,
    val quoted: Tweet?,
)

/**
 * ポストの本文を、Xが公開している埋め込み用のAPI（oEmbed）で読む。ログインはいらない。読めないときは null を返す。
 * 返信先、画像、長いポストの続きは分からない。
 */
class TweetReader(
    client: OkHttpClient = OkHttpClient(),
    private val official: String = "https://publish.x.com/oembed",
    private val shortLinks: String = "https://t.co/",
) : PostReader {
    private val client = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()

    override suspend fun read(url: String): SharedPost? {
        val id = tweetId(url) ?: return null
        val tweet = officialTweet(id, withQuoted = true) ?: return null
        val links = tweet.links.distinctBy(::urlKey)
        return SharedPost(
            title = "${tweet.name}（@${tweet.handle}）",
            note = tweet.toNote(),
            links = links.map { PostLink(it, note = tweet.toNote(without = it)) },
            imageUrl = null,
        )
    }

    private suspend fun destination(short: String): String? = withContext(Dispatchers.IO) {
        try {
            val direct = client.newBuilder().followRedirects(false).build()
            direct.newCall(Request.Builder().url(shortLinks + short.substringAfter("://t.co/")).head().build()).execute()
                .use { it.header("Location") }?.takeIf { it.startsWith("http") }
        } catch (_: IOException) {
            null
        }
    }

    /** 公式のAPIが返す、埋め込み用のHTMLから読む。リンクは短縮URLなので、行き先を1つずつ調べる */
    private suspend fun officialTweet(id: String, withQuoted: Boolean): Tweet? {
        val json = withContext(Dispatchers.IO) { load("$official?omit_script=1&dnt=1&lang=ja&url=https://x.com/i/status/$id") } ?: return null
        val body = Jsoup.parse(json.string("html") ?: return null).selectFirst("blockquote > p") ?: return null
        val links = mutableListOf<String>()
        var quoted: Tweet? = null
        var cut = false
        // 引用したポストへのリンクは最後に付くので、後ろから見る
        for (anchor in body.select("a").filter { hostOf(it.attr("href")) == "t.co" }.asReversed()) {
            if (anchor.text().startsWith("pic.")) {
                anchor.remove()
                continue
            }
            val url = destination(anchor.attr("href")) ?: continue
            val linked = tweetId(url)
            if (!isInsideX(url)) links.add(0, url)
            if (linked == id) {
                // 自分へのリンクは、画像か、長くて切れた本文の続き
                if ("/photo/" !in url && "/video/" !in url) cut = true
                anchor.remove()
                continue
            }
            if (linked != null && withQuoted && quoted == null) {
                quoted = officialTweet(linked, withQuoted = false)
                if (quoted != null) {
                    anchor.remove()
                    continue
                }
            }
            // リンクの前の改行は、このHTMLでは消えている
            val glued = (anchor.previousSibling() as? TextNode)?.wholeText?.lastOrNull()?.isWhitespace() == false
            anchor.text(if (glued) " $url" else url)
        }
        val text = body.wholeText().trim()
        return Tweet(
            id = id,
            name = json.string("author_name").orEmpty(),
            handle = json.string("author_url").orEmpty().substringAfterLast('/'),
            text = if (cut) text.trimEnd('…', ' ') + "…" else text,
            links = links,
            quoted = quoted,
        )
    }

    /** 削除済みや非公開なら null。電波の乱れなどは一度だけやり直す */
    private suspend fun load(url: String): JsonObject? {
        repeat(2) { attempt ->
            if (attempt > 0) delay(RETRY_MILLIS)
            try {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) return Json.parseToJsonElement(response.body.string()) as? JsonObject
                    if (response.code < 500 && response.code != 429) return null
                }
            } catch (_: IOException) {
                // もう一度試す
            } catch (_: SerializationException) {
                return null
            }
        }
        return null
    }
}

/** @param without ブックマークする方のURL。本文からは取り除く */
internal fun Tweet.toNote(without: String? = null): String {
    val body = if (without == null) text else text.cutUrl(without)
    // リンクだけのポストなら、メモに書くことはない
    if (body.isEmpty() && without != null && quoted == null) return ""
    return copy(text = body).note()
}

private fun Tweet.note(): String =
    "$name（@$handle）" + text.ifNotEmpty { "\n$it" } + quoted?.let { "\n\n引用\n${it.name}（@${it.handle}）" + it.text.ifNotEmpty { t -> "\n$t" } }.orEmpty()

/** URLを抜いたあとに残る、空の行や行末の空白も片付ける */
private fun String.cutUrl(url: String): String {
    val at = indexOf(url)
    if (at < 0) return this
    val before = substring(0, at)
    val after = substring(at + url.length)
    val joined = if (before.endsWith(' ') && after.startsWith(' ')) before + after.drop(1) else before + after
    return joined.replace(Regex("[ \\t]+(?=\\n|$)"), "").replace(Regex("\n{3,}"), "\n\n").trim()
}

private inline fun String.ifNotEmpty(block: (String) -> String): String = if (isEmpty()) "" else block(this)

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull


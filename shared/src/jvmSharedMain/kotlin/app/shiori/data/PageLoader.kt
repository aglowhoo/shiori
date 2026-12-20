package app.shiori.data

import java.io.ByteArrayInputStream
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** ブラウザと同じ名乗り方に、自分の名前を足したもの。ブラウザ以外を断るサイトでも読め、相手にはShioriだと分かる */
internal const val BROWSER =
    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36 Shiori/1.0"

/** 自分の名前だけ。ブラウザと同じ名乗り方を断るサイトに使う */
internal const val OWN_NAME = "Shiori/1.0"

private const val MAX_META_REFRESH = 2

internal sealed interface Page {
    data class Html(val document: Document) : Page
    data class Image(val url: String) : Page
    /** ページがない、HTMLではないなど */
    data object Missing : Page
    data object Offline : Page
}

/**
 * ブラウザと同じ名乗り方で頼む。名乗らないと、断ったり別の内容を返したりするサイトがある。
 * 逆に、Wikipediaのようにブラウザのふりを断るサイトには、名乗り直してもう一度だけ頼む
 */
internal fun OkHttpClient.ask(request: Request): Response {
    fun send(name: String) = newCall(request.newBuilder().header("User-Agent", name).build()).execute()
    val response = send(BROWSER)
    if (response.code != 403 && response.code != 429) return response
    response.close()
    return send(OWN_NAME)
}

/** ページを読み込む。別のページへ転送するだけのHTMLなら、転送先まで追う */
internal fun OkHttpClient.loadPage(url: String, maxBytes: Long, refreshLeft: Int = MAX_META_REFRESH): Page =
    try {
        val request = Request.Builder().url(url)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "ja,en;q=0.8")
            .build()
        ask(request).use { response ->
            val type = response.body.contentType()
            val finalUrl = response.request.url.toString()
            when {
                response.code >= 500 || response.code == 429 -> Page.Offline
                !response.isSuccessful -> Page.Missing
                type?.type == "image" -> Page.Image(finalUrl)
                type != null && "html" !in type.subtype -> Page.Missing
                else -> {
                    val source = response.body.source()
                    source.request(maxBytes)
                    val bytes = source.buffer.readByteArray(minOf(source.buffer.size, maxBytes))
                    // 文字コードの指定がなければ、jsoupがHTML内のmetaタグから判定する
                    val doc = Jsoup.parse(ByteArrayInputStream(bytes), type?.charset()?.name(), finalUrl)
                    val next = if (refreshLeft > 0) doc.refreshTarget() else null
                    if (next != null) loadPage(next, maxBytes, refreshLeft - 1) else Page.Html(doc)
                }
            }
        }
    } catch (_: IOException) {
        Page.Offline
    } catch (_: IllegalArgumentException) {
        Page.Missing // URLとして解釈できない
    }

package app.shiori.data

import app.shiori.model.dominantColor
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.internal.StringUtil
import org.jsoup.nodes.Document

private const val MAX_HTML_BYTES = 2L * 1024 * 1024
private const val MAX_ICON_BYTES = 512L * 1024
/** 画像の大きさは先頭に書かれているので、全部は読まない */
private const val MAX_PROBE_BYTES = 128L * 1024
private const val MAX_PROBES = 5

/** ページのHTMLから、タイトル・説明・サムネイルのURLを読み取る */
class HtmlMetaFetcher(
    client: OkHttpClient = OkHttpClient(),
) : PageMetaFetcher {
    private val client = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    override suspend fun fetch(url: String): FetchResult = withContext(Dispatchers.IO) {
        when (val page = client.loadPage(url, MAX_HTML_BYTES)) {
            is Page.Html -> FetchResult.Success(page.document.readMeta().withOwnCover(page.document))
            is Page.Image -> FetchResult.Success(PageMeta(imageUrl = page.url))
            Page.Missing -> FetchResult.Unavailable
            Page.Offline -> FetchResult.Offline
        }
    }

    /** サイトが用意した画像がなければ、本文の画像を探す。それもなければ、題名の表紙に使うアイコンの色を調べる */
    private fun PageMeta.withOwnCover(doc: Document): PageMeta {
        if (imageUrl != null) return this
        var probes = 0
        val picture = doc.imageCandidates().firstOrNull { candidate ->
            candidate.size != null || probes++ < MAX_PROBES &&
                download(candidate.url, MAX_PROBE_BYTES)?.let(ImageReader::size)?.let(::isCoverSize) == true
        }
        if (picture != null) return copy(imageUrl = picture.url)

        val icon = iconUrl ?: StringUtil.resolve(doc.baseUri(), "/favicon.ico").takeIf { it.startsWith("http") } ?: return this
        val pixels = download(icon, MAX_ICON_BYTES)?.let(ImageReader::pixels) ?: return this
        return copy(iconUrl = icon, siteColor = siteColor ?: dominantColor(pixels))
    }

    /** サムネイルのための追加の通信。失敗しても、ページ情報の取得は成功のままにする */
    private fun download(url: String, limit: Long): ByteArray? =
        try {
            client.ask(Request.Builder().url(url).build()).use { response ->
                if (!response.isSuccessful) return null
                val source = response.body.source()
                source.request(limit)
                source.buffer.readByteArray(minOf(source.buffer.size, limit))
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
}

internal fun Document.readMeta() = PageMeta(
    title = meta("og:title", "twitter:title") ?: title().trim(),
    description = meta("og:description", "twitter:description", "description").orEmpty(),
    siteName = meta("og:site_name", "application-name").orEmpty(),
    imageUrl = metaUrl("og:image:secure_url", "og:image:url", "og:image", "twitter:image", "twitter:image:src")
        ?: linkUrl("link[rel=image_src]"),
    iconUrl = linkUrl("link[rel~=(?i)apple-touch-icon]") ?: linkUrl("link[rel~=(?i)icon]"),
    siteColor = themeColor(),
)

/** 題名のない、別のページへ転送するだけのHTMLなら、その転送先 */
internal fun Document.refreshTarget(): String? {
    if (title().isNotBlank() || metaElement("og:title") != null) return null
    val content = select("meta[http-equiv=refresh]").firstOrNull()?.attr("content") ?: return null
    val target = Regex("""url\s*=\s*['"]?([^'"]+)""", RegexOption.IGNORE_CASE).find(content)?.groupValues?.get(1) ?: return null
    return StringUtil.resolve(baseUri(), target.trim()).takeIf { it.startsWith("http") }
}

private fun Document.metaElement(name: String) =
    select("meta").firstOrNull {
        (it.attr("property").equals(name, true) || it.attr("name").equals(name, true)) &&
            it.attr("content").isNotBlank()
    }

private fun Document.meta(vararg names: String): String? =
    names.firstNotNullOfOrNull { metaElement(it)?.attr("content")?.trim() }

private fun Document.metaUrl(vararg names: String): String? =
    names.firstNotNullOfOrNull { name -> metaElement(name)?.absUrl("content")?.takeIf { it.startsWith("http") } }

private fun Document.linkUrl(query: String): String? =
    select(query).firstNotNullOfOrNull { link ->
        link.absUrl("href").takeIf { it.startsWith("http") && !it.endsWith(".svg") }
    }

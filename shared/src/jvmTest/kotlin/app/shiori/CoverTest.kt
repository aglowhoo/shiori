package app.shiori

import app.shiori.data.FetchResult
import app.shiori.data.HtmlMetaFetcher
import app.shiori.data.PageMeta
import app.shiori.data.imageCandidates
import app.shiori.data.parseCssColor
import app.shiori.data.themeColor
import app.shiori.model.Bookmark
import app.shiori.model.contrastWithWhite
import app.shiori.model.coverColor
import app.shiori.model.dominantColor
import app.shiori.model.hslOf
import com.sun.net.httpserver.HttpServer
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup

class CoverTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() }
    private val base = "http://127.0.0.1:${server.address.port}"

    @AfterTest fun stop() = server.stop(0)

    private fun serve(path: String, type: String, body: ByteArray) {
        server.createContext(path) { exchange ->
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
    }

    private fun png(width: Int, height: Int, color: Color): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply { this.color = color; fillRect(0, 0, width, height) }.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun fetch(path: String): PageMeta = runBlocking {
        (HtmlMetaFetcher().fetch(base + path) as FetchResult.Success).meta
    }

    private fun bookmark(url: String, siteColor: Int?) = Bookmark(
        id = "a", url = url, title = "", description = "", siteName = "", imageUrl = null, imageRatio = null,
        iconUrl = null, siteColor = siteColor, memo = "", sourceUrl = null, folderId = null, tags = emptyList(), isLoading = false, createdAt = 0,
    )

    @Test fun skipsDecorationsAndAds() {
        val doc = Jsoup.parse(
            """<nav><img src="/menu.png" width="400" height="300"></nav>
            <article><img src="/logo.png"><img src="/img/ads/1.png" width="300" height="250">
            <img src="/thin.png" width="728" height="90"><img src="data:image/gif;base64,AA" data-src="/photo.jpg">
            <img src="/uploads/second.jpg" width="800" height="600"></article><aside><img src="/other.jpg"></aside>""",
            "https://example.com/a",
        )
        assertEquals(
            listOf("https://example.com/photo.jpg", "https://example.com/uploads/second.jpg"),
            doc.imageCandidates().map { it.url },
        )
    }

    @Test fun usesFirstLargeEnoughPictureInBody() {
        serve("/small.png", "image/png", png(40, 40, Color.RED))
        serve("/large.png", "image/png", png(640, 400, Color.RED))
        serve("/a", "text/html", """<title>t</title><main><img src="/small.png"><img src="/gone.png"><img src="/large.png"></main>""".toByteArray())
        assertEquals("$base/large.png", fetch("/a").imageUrl)
    }

    @Test fun takesColorFromIconWhenPageHasNoPicture() {
        serve("/favicon.ico", "image/png", png(32, 32, Color(0x1D, 0x9B, 0xF0)))
        serve("/a", "text/html", """<title>t</title><meta name="theme-color" content="#ffffff"><p>文章だけ</p>""".toByteArray())
        val meta = fetch("/a")
        assertNull(meta.imageUrl)
        assertEquals("$base/favicon.ico", meta.iconUrl)
        assertEquals(0xFF1D9BF0.toInt(), meta.siteColor)
    }

    @Test fun givesItsOwnNameWhenRefusedAsBrowser() {
        server.createContext("/refuses") { exchange ->
            val body = "<title>題名</title>".toByteArray()
            if (exchange.requestHeaders.getFirst("User-Agent").startsWith("Mozilla")) exchange.sendResponseHeaders(429, -1) else {
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            }
            exchange.close()
        }
        assertEquals("題名", fetch("/refuses").title)
    }

    @Test fun keepsPageInfoWhenIconIsMissing() {
        serve("/a", "text/html", "<title>題名</title>".toByteArray())
        val meta = fetch("/a")
        assertEquals("題名", meta.title)
        assertNull(meta.siteColor)
    }

    @Test fun ignoresColorlessThemeColor() {
        fun theme(content: String) = Jsoup.parse("""<meta name="theme-color" content="$content">""").themeColor()
        assertEquals(0xFF41C9B4.toInt(), theme("#41C9B4"))
        assertNull(theme("#fff"))
        assertNull(theme("var(--x)"))
        assertEquals(0xFF336699.toInt(), parseCssColor("#369"))
        assertEquals(0xFF0A141E.toInt(), parseCssColor("rgb(10, 20, 30)"))
    }

    @Test fun dominantColorIgnoresWhiteAndTransparent() {
        val pixels = IntArray(100) { if (it < 70) -1 else if (it < 90) 0x00FF0000 else 0xFF2060C0.toInt() }
        assertEquals(0xFF2060C0.toInt(), dominantColor(pixels))
        assertNull(dominantColor(IntArray(100) { if (it % 2 == 0) -1 else 0xFF000000.toInt() }))
    }

    @Test fun coverKeepsHueAndStaysReadable() {
        for (site in listOf(0xFFFFE100, 0xFF41C9B4, 0xFFFF0000, 0xFF00FF00, 0xFF0A1A66, 0xFF1D9BF0).map { it.toInt() }) {
            val cover = coverColor(bookmark("https://example.com", site))
            assertTrue(contrastWithWhite(cover) >= 4.5f)
            val gap = abs(hslOf(cover).hue - hslOf(site).hue)
            assertTrue(minOf(gap, 360 - gap) < 4f)
        }
        // 色が分からないサイトも、いつも同じ色になる
        val unknown = coverColor(bookmark("https://example.com/1", null))
        assertNotNull(unknown)
        assertEquals(unknown, coverColor(bookmark("https://example.com/2", null)))
    }
}

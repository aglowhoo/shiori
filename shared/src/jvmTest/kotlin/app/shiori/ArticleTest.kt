package app.shiori

import app.shiori.data.ArticleParser
import app.shiori.data.ArticleResult
import app.shiori.data.ArticleStore
import app.shiori.data.ImageReader
import app.shiori.data.extractArticle
import app.shiori.model.ArticleBlock
import app.shiori.model.ArticleBlock.Words
import app.shiori.model.RichText
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup

class ArticleTest {
    private val responses = mutableMapOf<String, Pair<String, ByteArray>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val (type, body) = responses[exchange.requestURI.path] ?: ("text/html" to ByteArray(0))
            if (body.isEmpty()) exchange.sendResponseHeaders(404, -1) else {
                exchange.responseHeaders.add("Content-Type", type)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            }
            exchange.close()
        }
        start()
    }
    private val host = "http://127.0.0.1:${server.address.port}"
    private val dir: File = createTempDirectory("articles").toFile()
    private val store = ArticleStore(dir)

    @AfterTest fun stop() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun blocks(html: String) = ArticleParser { null }.parse(Jsoup.parseBodyFragment(html).body())
    private fun texts(html: String) = blocks(html).filterIsInstance<Words>().map { it.text.text }

    private val long = "この段落は、本文として十分な長さになるように書いた文章です。句読点もあり、読み物として自然な形をしています。"
    private fun page(content: String) =
        "<html><head><title>題名</title></head><body><nav><a href='/'>ホーム</a><a href='/b'>一覧</a></nav><article>$content</article><footer>著作権</footer></body></html>"

    @Test fun splitsParagraphsAndLines() {
        val found = blocks("<p>一つ目\n  の文</p><div>二行の<br>文章<br><br>次の段落</div><p>  </p>").map { it as Words }
        assertEquals(listOf("一つ目の文", "二行の", "文章", "次の段落"), found.map { it.text.text })
        assertEquals(listOf(false, false, true, false), found.map { it.isTight })
        assertEquals(listOf("two words and 日本語 mixed"), texts("<p>two\n words  and\n日本語 mixed</p>"))
    }

    @Test fun keepsMarksAcrossLines() {
        val (first, second) = blocks("<p>前 <b>太い<br>字</b>と<a href='https://e.com/'> リンク</a></p>").map { (it as Words).text }
        assertEquals(RichText("前太い", listOf(RichText.Mark(RichText.Kind.Bold, 1, 3))), first)
        assertEquals("字と リンク".replace(" ", ""), second.text)
        assertEquals(
            listOf(RichText.Mark(RichText.Kind.Bold, 0, 1), RichText.Mark(RichText.Kind.Link, 2, 5, "https://e.com/")),
            second.marks,
        )
    }

    @Test fun readsListsQuotesCodeAndTables() {
        val found = blocks(
            """<h2>見出し</h2><ol start="3"><li>三<ul><li><p>内側</p><p>続き</p></li></ul></li><li>四</li></ol>
            <blockquote><p>引用</p></blockquote><pre><code>fun a() {
    b()
}
</code></pre><table><tr><th>名前</th><th>値</th></tr><tr><td>甲</td><td><b>1</b></td></tr></table>
            <table><tr><td><p>段組み</p></td></tr></table>""",
        )
        assertEquals(Words(RichText("見出し"), level = 2), found[0])
        assertEquals(Words(RichText("三"), indent = 1, marker = "3."), found[1])
        assertEquals(Words(RichText("内側"), indent = 2, marker = "・"), found[2])
        assertEquals(Words(RichText("続き"), indent = 2), found[3])
        assertEquals(Words(RichText("四"), indent = 1, marker = "4."), found[4])
        assertEquals(Words(RichText("引用"), isQuote = true), found[5])
        assertEquals(ArticleBlock.Code("fun a() {\n    b()\n}"), found[6])
        val table = assertIs<ArticleBlock.Table>(found[7])
        assertTrue(table.hasHeader)
        assertEquals(listOf("甲", "1"), table.rows[1].map { (it.single() as Words).text.text })
        assertEquals(Words(RichText("段組み")), found[8])
    }

    @Test fun keepsPicturesInTables() {
        val table = blocks(
            """<table><tr><td><a href="/a"><img src="https://e.com/a.png" alt="地図" width="330" height="170"></a><p>説明</p><p>続き</p></td></tr>
            <tr><th>場所</th><td>海</td></tr></table>""",
        ).single() as ArticleBlock.Table
        val picture = ArticleBlock.Picture("https://e.com/a.png", null, "地図", 330, 170)
        assertEquals(listOf(listOf(picture, Words(RichText("説明\n続き")))), table.rows[0])
        assertEquals(2, table.rows[1].size)
    }

    @Test fun keepsRubyReadings() {
        assertEquals(listOf("私（わたくし）は憚（はば）かる"), texts("<ruby><rb>私</rb><rp>（</rp><rt>わたくし</rt><rp>）</rp></ruby>は<ruby>憚<rt>はば</rt></ruby>かる"))
    }

    @Test fun extractsOnlyTheArticle() {
        val html = page(
            "<h1>題名</h1><p>$long</p><p>$long<br>$long</p><script>alert(1)</script>" +
                "<p onclick='x()' style='color:red'>外字は<img class='gaiji' src='/g.png' alt='※(外字)'>、<a href='/next'>次</a>と<a href='#top'>上</a>。$long</p>",
        )
        val body = assertNotNull(Jsoup.parse(html, "https://e.com/a").extractArticle())
        val found = texts(body.html())
        assertTrue(found.none { "ホーム" in it || "著作権" in it || "alert" in it })
        assertTrue("外字は※(外字)、次と上。$long" in found)
        assertEquals(3, found.count { it == long })
        assertEquals(listOf("https://e.com/next"), body.select("a").map { it.attr("href") })
        assertFalse("style" in body.html() || "onclick" in body.html())
        assertNull(Jsoup.parse(page("<p>ログインしてください</p>"), "https://e.com/a").extractArticle())
    }

    @Test fun savesPicturesForOffline() = runBlocking {
        fun png(width: Int, height: Int) = ByteArrayOutputStream().also { out ->
            // 圧縮しても重いままになるよう、ばらばらの色で埋める
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, Random.nextInt())
            ImageIO.write(image, "png", out)
        }.toByteArray()
        responses["/small.png"] = "image/png" to png(300, 200)
        responses["/big.png"] = "image/png" to png(2400, 1200)
        val html = page("<p>$long</p><img data-src='/small.png' src='data:image/gif;base64,AAAA'><p>$long</p><img src='/big.png'><p>$long</p><img src='/gone.png'><p>$long</p>")
        responses["/page"] = "text/html; charset=utf-8" to html.toByteArray()

        val found = assertIs<ArticleResult.Found>(store.fetch("id", "$host/page"))
        val pictures = store.parse("id", found.html).filterIsInstance<ArticleBlock.Picture>()
        assertEquals(listOf("$host/small.png", "$host/big.png", "$host/gone.png"), pictures.map { it.url })
        assertEquals(listOf(300 to 200, 1600 to 800, null to null), pictures.map { it.width to it.height })
        assertEquals(1600 to 800, ImageReader.size(File(assertNotNull(pictures[1].file)).readBytes()))
        assertNull(pictures[2].file)

        store.keepOnly(setOf("id"))
        assertTrue(File(assertNotNull(pictures[0].file)).exists())
        store.keepOnly(emptySet())
        assertFalse(File(assertNotNull(pictures[0].file)).exists())
    }

    @Test fun rendersPagesBuiltByScripts() = runBlocking {
        responses["/app"] = "text/html" to "<html><body><div id='root'></div><script src='a.js'></script></body></html>".toByteArray()
        assertEquals(ArticleResult.Unreadable, store.fetch("id", "$host/app"))
        val rendered = ArticleStore(dir, renderer = { page("<p>$long</p><p>$long</p>") }).fetch("id", "$host/app")
        assertEquals(listOf(long, long), texts(assertIs<ArticleResult.Found>(rendered).html))
        assertEquals(ArticleResult.Unreadable, store.fetch("id", "$host/missing"))
        assertEquals(ArticleResult.Offline, store.fetch("id", "http://127.0.0.1:1/"))
    }
}

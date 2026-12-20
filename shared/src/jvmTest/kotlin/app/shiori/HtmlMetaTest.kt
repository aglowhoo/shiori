package app.shiori

import app.shiori.data.readMeta
import app.shiori.data.refreshTarget
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.jsoup.Jsoup

class HtmlMetaTest {
    private fun parse(html: ByteArray, charset: String?, url: String) =
        Jsoup.parse(ByteArrayInputStream(html), charset, url)

    @Test fun readsOpenGraph() {
        val html = """<html><head><title>t</title>
            <meta property="og:title" content="見出し"><meta property="og:image" content="/img/a.png">
            <meta name="description" content="説明"><link rel="shortcut icon" href="/favicon.ico"></head></html>"""
        val meta = parse(html.toByteArray(), "UTF-8", "https://example.com/post/1").readMeta()
        assertEquals("見出し", meta.title)
        assertEquals("説明", meta.description)
        assertEquals("https://example.com/img/a.png", meta.imageUrl)
        assertEquals("https://example.com/favicon.ico", meta.iconUrl)
    }

    @Test fun detectsShiftJis() {
        val html = """<html><head><meta charset="Shift_JIS"><title>日本語の題名</title></head></html>"""
        val meta = parse(html.toByteArray(Charset.forName("Shift_JIS")), null, "https://example.com/").readMeta()
        assertEquals("日本語の題名", meta.title)
        assertNull(meta.imageUrl)
    }

    @Test fun followsOnlyPagesThatJustRedirect() {
        val refresh = """<meta http-equiv="refresh" content="1; url=/docs/start.html"/>"""
        val url = "https://example.com/docs/old.html"
        assertEquals("https://example.com/docs/start.html", parse(refresh.toByteArray(), "UTF-8", url).refreshTarget())
        // 定期的に再読み込みするだけの普通のページは追いかけない
        assertNull(parse("<title>速報</title>$refresh".toByteArray(), "UTF-8", url).refreshTarget())
    }
}

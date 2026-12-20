package app.shiori

import app.shiori.data.extractUrl
import app.shiori.data.parseTypedUrl
import app.shiori.data.titleHint
import app.shiori.data.urlKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class UrlToolsTest {
    @Test fun extractsUrlFromSharedText() {
        assertEquals("https://example.com/a?b=1", extractUrl("面白い記事 https://example.com/a?b=1 です"))
        assertEquals("https://example.com/a", extractUrl("「https://example.com/a」を読んだ"))
        assertEquals("https://example.com/a", extractUrl("(https://example.com/a)."))
        assertEquals("https://ja.wikipedia.org/wiki/A_(B)", extractUrl("https://ja.wikipedia.org/wiki/A_(B)"))
        assertNull(extractUrl("URLなし"))
        assertNull(extractUrl("https:///"))
    }

    @Test fun acceptsTypedDomain() {
        assertEquals("https://example.com/x", parseTypedUrl(" example.com/x "))
        assertNull(parseTypedUrl("ただの文章"))
    }

    @Test fun takesTitleFromSharedText() {
        assertEquals("件名", titleHint("件名", "https://example.com"))
        assertEquals("記事名", titleHint(null, "記事名\nhttps://example.com"))
        assertEquals("", titleHint(null, "https://example.com"))
    }

    @Test fun ignoresTrackingWhenComparing() {
        assertEquals(urlKey("https://example.com/a"), urlKey("http://www.example.com/a/?utm_source=x#top"))
        assertEquals(urlKey("https://x.com/u/status/1"), urlKey("https://twitter.com/u/status/1?s=20&t=abc"))
        assertNotEquals(urlKey("https://example.com/?id=1"), urlKey("https://example.com/?id=2"))
        assertNotEquals(urlKey("https://example.com/#/a"), urlKey("https://example.com/#/b"))
        // x.com以外の s や t は意味を持つことがあるので残す
        assertNotEquals(urlKey("https://example.com/?s=cat"), urlKey("https://example.com/?s=dog"))
    }
}

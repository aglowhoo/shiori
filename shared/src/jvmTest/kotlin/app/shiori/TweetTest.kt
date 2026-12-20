package app.shiori

import app.shiori.data.PostLink
import app.shiori.data.SharedPost
import app.shiori.data.TweetReader
import app.shiori.data.applyEdit
import app.shiori.data.mergeNote
import app.shiori.data.tweetId
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class TweetTest {
    private val failures = mutableMapOf<String, Int>()
    /** 公式のAPIが返す、ポストのIDごとの本文のHTML */
    private val embeds = mutableMapOf<String, String>()
    private val shortLinks = mutableMapOf<String, String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/oembed") { exchange ->
            val id = exchange.requestURI.query.substringAfterLast('/')
            val left = failures[id] ?: 0
            if (left > 0) failures[id] = left - 1
            val html = embeds[id]?.takeIf { left == 0 }
            val body = html?.let {
                buildJsonObject {
                    put("author_name", "名前")
                    put("author_url", "https://x.com/who")
                    put("html", """<blockquote class="twitter-tweet"><p lang="ja" dir="ltr">$it</p>&mdash; 名前 (@who) <a href="https://x.com/who/status/1">2026年12月6日</a></blockquote>""")
                }.toString().toByteArray()
            }
            exchange.sendResponseHeaders(if (left > 0) 503 else if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
            body?.let(exchange.responseBody::write)
            exchange.close()
        }
        createContext("/short/") { exchange ->
            shortLinks[exchange.requestURI.path.substringAfterLast('/')]?.let { exchange.responseHeaders.add("Location", it) }
            exchange.sendResponseHeaders(301, -1)
            exchange.close()
        }
        start()
    }
    @AfterTest fun stop() = server.stop(0)

    private fun read(id: String): SharedPost? = runBlocking {
        val host = "http://127.0.0.1:${server.address.port}"
        TweetReader(official = "$host/oembed", shortLinks = "$host/short/").read("https://x.com/a/status/$id?s=20")
    }

    private fun note(id: String) = read(id)!!.note

    @Test fun recognizesTweetUrls() {
        assertEquals("20", tweetId("https://x.com/jack/status/20?s=20"))
        assertEquals("20", tweetId("https://mobile.twitter.com/i/web/status/20"))
        assertEquals("20", tweetId("https://www.twitter.com/jack/statuses/20/photo/1"))
        assertNull(tweetId("https://x.com/jack"))
        assertNull(tweetId("https://example.com/jack/status/20"))
    }

    private fun link(short: String, shown: String = "https://t.co/$short") = """<a href="https://t.co/$short">$shown</a>"""

    @Test fun readsOfficialApiWhenRefused() {
        shortLinks += mapOf("a" to "https://example.com/1", "b" to "https://example.org/2", "pic" to "https://twitter.com/who/status/1/photo/1")
        embeds["1"] = """読んだ &amp; 良かった <a href="https://x.com/hashtag/本?src=hash">#本</a><br><br>1つ目${link("a")}<br>2つ目 ${link("b")} ${link("pic", "pic.twitter.com/pic")}"""
        val post = read("1")!!
        assertEquals("名前（@who）", post.title)
        assertEquals(
            listOf(
                PostLink("https://example.com/1", "名前（@who）\n読んだ & 良かった #本\n\n1つ目\n2つ目 https://example.org/2"),
                PostLink("https://example.org/2", "名前（@who）\n読んだ & 良かった #本\n\n1つ目 https://example.com/1\n2つ目"),
            ),
            post.links,
        )
        // リンクだけのポストは、メモに書くことがない
        embeds["2"] = link("a")
        assertEquals("", read("2")!!.links.single().note)
    }

    @Test fun readsQuotedAndLongPostsFromOfficialApi() {
        shortLinks += mapOf("q" to "https://twitter.com/b/status/9", "self" to "https://twitter.com/i/web/status/1", "gone" to "https://x.com/b/status/404", "deep" to "https://x.com/c/status/7")
        embeds["7"] = "引用元の引用元"
        embeds["9"] = "引用元 ${link("deep")}"
        embeds["1"] = "長い文の途中… ${link("self")} ${link("q")}"
        assertEquals("名前（@who）\n長い文の途中…\n\n引用\n名前（@who）\n引用元 https://x.com/c/status/7", note("1"))
        // 引用元が読めないときや、行き先が分からないときは、リンクを残す
        embeds["2"] = "これ ${link("gone")}"
        assertEquals("名前（@who）\nこれ https://x.com/b/status/404", note("2"))
        embeds["3"] = "これ ${link("unknown")}"
        assertEquals("名前（@who）\nこれ https://t.co/unknown", note("3"))
        assertEquals(emptyList(), read("3")!!.links)
    }

    @Test fun retriesOnceThenGivesUp() {
        embeds["1"] = "本文"
        failures["1"] = 1
        assertEquals("名前（@who）\n本文", note("1"))
        assertNull(read("404"))
    }

    @Test fun mergesNoteWithoutLosingOrRepeating() {
        assertEquals("A（@a）\n本文", mergeNote("", "A（@a）\n本文"))
        assertEquals("あとで\n\nA（@a）\n本文", mergeNote("あとで", "A（@a）\n本文"))
        // 取り直しても二重に入らない。途中を自分で直していても同じ
        assertEquals("A（@a）\n直した", mergeNote("A（@a）\n直した", "A（@a）\n本文"))
        assertEquals("あとで", mergeNote("あとで", ""))
    }

    @Test fun keepsNoteThatArrivedWhileTyping() {
        assertEquals("自分のメモ\n\n本文", applyEdit(current = "本文", before = "", after = "自分のメモ"))
        assertEquals("あとで読む\n\n本文", applyEdit(current = "あとで\n\n本文", before = "あとで", after = "あとで読む"))
        assertEquals("本文", applyEdit(current = "あとで\n\n本文", before = "あとで", after = ""))
        // 本文が見えている状態で消したのなら、消したまま
        assertEquals("あとで", applyEdit(current = "あとで\n\n本文", before = "あとで\n\n本文", after = "あとで"))
        assertEquals("", applyEdit(current = "本文", before = "本文", after = ""))
    }
}

package app.shiori.data

import app.shiori.model.ArticleBlock
import app.shiori.model.RichText
import app.shiori.model.RichText.Kind
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** 整えた本文のHTMLを、上から順に並べる部品に分ける */
internal class ArticleParser(private val fileOf: (url: String) -> String?) {
    private val blocks = mutableListOf<ArticleBlock>()
    private var line = Line()
    private val open = mutableListOf<OpenMark>()
    /** 次の文章を、前の段落とくっつけて置く */
    private var tight = false
    private var marker: String? = null
    private var context = Context()

    private class OpenMark(val kind: Kind, val link: String, var start: Int)

    private data class Context(
        val level: Int = 0,
        val indent: Int = 0,
        val isQuote: Boolean = false,
        val isCaption: Boolean = false,
    )

    fun parse(body: Element): List<ArticleBlock> {
        children(body)
        flush()
        // 中身がなくなった区切り線が、先頭や末尾に残ることがある
        return blocks.dropWhile { it == ArticleBlock.Rule }.dropLastWhile { it == ArticleBlock.Rule }
    }

    private fun children(element: Element) = element.childNodes().forEach(::visit)

    private fun visit(node: Node) {
        when (node) {
            is TextNode -> line.append(node.wholeText)
            is Element -> visit(node)
        }
    }

    private fun visit(element: Element) {
        when (val name = element.normalName()) {
            "br" -> {
                // 2つ続いた改行は段落の切れ目、1つなら行を変えるだけ
                val hadText = flush()
                tight = hadText
            }
            "b", "strong" -> marked(Kind.Bold, element)
            // 日本語には斜体がなく、読みにくくなるので太字にする（青空文庫の傍点など）
            "i", "em", "cite" -> marked(if (element.text().any(::isJapanese)) Kind.Bold else Kind.Italic, element)
            "code", "kbd", "samp" -> marked(Kind.Code, element)
            "a" -> marked(Kind.Link, element, element.attr("href"))
            "rt" -> if (element.parent()?.selectFirst("rp") != null) children(element) else {
                line.append("（")
                children(element)
                line.append("）")
            }
            "h1", "h2", "h3", "h4", "h5", "h6" -> within(context.copy(level = (name[1] - '0').coerceAtMost(4))) { children(element) }
            "blockquote" -> within(context.copy(isQuote = true)) { children(element) }
            "figcaption", "caption" -> within(context.copy(isCaption = true)) { children(element) }
            "ul", "ol" -> list(element, ordered = name == "ol")
            "dt", "summary" -> within(context) { marked(Kind.Bold, element) }
            "dd" -> within(context.copy(indent = context.indent + 1)) { children(element) }
            "pre" -> separate {
                val code = element.wholeText().trim('\n').trimEnd()
                if (code.isNotBlank()) blocks += ArticleBlock.Code(code)
            }
            "hr" -> separate { if (blocks.lastOrNull() != ArticleBlock.Rule) blocks += ArticleBlock.Rule }
            "img" -> picture(element)
            "table" -> table(element)
            in INLINE -> children(element)
            else -> within(context) { children(element) }
        }
    }

    private fun marked(kind: Kind, element: Element, link: String = "") {
        val mark = OpenMark(kind, link, line.length)
        open += mark
        children(element)
        open -= mark
        line.mark(kind, mark.start, link)
    }

    private fun within(next: Context, block: () -> Unit) = separate {
        val before = context
        context = next
        block()
        flush()
        context = before
    }

    private fun separate(block: () -> Unit) {
        flush()
        tight = false
        block()
        tight = false
    }

    private fun list(element: Element, ordered: Boolean) {
        var number = element.attr("start").toIntOrNull() ?: 1
        within(context.copy(indent = context.indent + 1)) {
            for (item in element.children()) {
                if (item.normalName() != "li") {
                    visit(item)
                    continue
                }
                marker = if (ordered) "${number++}." else "・"
                within(context) { children(item) }
                marker = null
            }
        }
    }

    private fun picture(element: Element) {
        val url = element.attr("src")
        if (url.isEmpty()) return
        flush()
        tight = false
        blocks += ArticleBlock.Picture(
            url, fileOf(url), element.attr("alt").trim(),
            width = element.attr("width").toIntOrNull()?.takeIf { it > 0 },
            height = element.attr("height").toIntOrNull()?.takeIf { it > 0 },
        )
    }

    private fun table(element: Element) {
        val rows = element.select("tr").map { row -> row.children().filter { it.normalName() == "td" || it.normalName() == "th" } }
            .filter { it.isNotEmpty() }
        // 段組みのために表を使っているページは、中身を順に読む
        val isLayout = element.selectFirst("table table, td pre, td ul, td ol, td h2, td h3") != null || rows.all { it.size == 1 }
        if (isLayout) return within(context) { children(element) }
        element.selectFirst("caption")?.let(::visit)
        separate {
            blocks += ArticleBlock.Table(
                rows.map { cells -> cells.map(::cell) },
                hasHeader = rows.first().all { it.normalName() == "th" },
            )
        }
    }

    /** マスの中の文章と画像。続いた文章は、改行でつないで1つにする */
    private fun cell(element: Element): List<ArticleBlock> {
        val parts = mutableListOf<ArticleBlock>()
        for (block in ArticleParser(fileOf).parse(element)) {
            val last = parts.lastOrNull()
            when {
                block is ArticleBlock.Picture -> parts += block
                block !is ArticleBlock.Words -> Unit
                last is ArticleBlock.Words -> parts[parts.lastIndex] = ArticleBlock.Words(joined(last.text, block.text))
                else -> parts += ArticleBlock.Words(block.text)
            }
        }
        return parts
    }

    private fun joined(a: RichText, b: RichText): RichText {
        val shift = a.text.length + 1
        return RichText(a.text + "\n" + b.text, a.marks + b.marks.map { it.copy(start = it.start + shift, end = it.end + shift) })
    }

    /** たまった文章を1つのかたまりにする。空なら何もせず false */
    private fun flush(): Boolean {
        // 太字などの途中で行が変わったら、いったん閉じて次の行で続ける
        for (mark in open) {
            line.mark(mark.kind, mark.start, mark.link)
            mark.start = 0
        }
        val text = line.finish()
        line = Line()
        if (text.text.isEmpty()) return false
        blocks += ArticleBlock.Words(
            text, context.level, context.indent, marker, context.isQuote, context.isCaption,
            isTight = tight && blocks.lastOrNull() is ArticleBlock.Words,
        )
        marker = null
        tight = false
        return true
    }

    /** 1つのかたまりになるまで文字をためる */
    private class Line {
        private val text = StringBuilder()
        private val marks = mutableListOf<RichText.Mark>()
        private var pendingSpace = false
        val length: Int get() = text.length

        /** HTMLの改行や続いた空白は1つの空白として扱う。ただし和文の間には空白を入れない */
        fun append(raw: String) {
            for (c in raw) {
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000C') {
                    pendingSpace = true
                    continue
                }
                if (c == '​' || c == '﻿') continue
                if (pendingSpace && text.isNotEmpty() && !(isJapanese(text.last()) && isJapanese(c))) text.append(' ')
                pendingSpace = false
                text.append(c)
            }
        }

        fun mark(kind: Kind, start: Int, link: String) {
            if (text.length > start) marks += RichText.Mark(kind, start, text.length, link)
        }

        fun finish(): RichText {
            // 字下げの全角空白は残す。文字のない行は捨てる
            val end = text.indexOfLast { !it.isWhitespace() && it != ' ' } + 1
            return RichText(
                text.substring(0, end),
                marks.mapNotNull { mark ->
                    // 印が、間に入った空白から始まらないようにする
                    val from = (mark.start until minOf(mark.end, end)).firstOrNull { !text[it].isWhitespace() }
                    from?.let { mark.copy(start = it, end = minOf(mark.end, end)) }
                },
            )
        }
    }

    private companion object {
        fun isJapanese(c: Char) = c in '　'..'鿿' || c in '豈'..'﫿' || c in '＀'..'￯'

        val INLINE = setOf(
            "span", "u", "s", "del", "ins", "small", "big", "sub", "sup", "mark", "font", "abbr", "time", "q", "label",
            "ruby", "rb", "rp", "rtc", "var", "dfn", "wbr", "bdi", "bdo", "tt", "data", "picture", "source",
        )
    }
}

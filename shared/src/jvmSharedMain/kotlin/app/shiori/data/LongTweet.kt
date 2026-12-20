package app.shiori.data

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 約280字を超えるツイートの全文を、XのWebページから取り出す。
 * ページの中のスクリプトに、JSONを文字列にしたもの（value:"{\"data\":...}"）として入っている。
 * @return 全文のID（埋め込み用の窓口が返す note_tweet の id と同じ）→ 本文とリンク
 */
internal fun longTexts(html: String): Map<String, JsonObject> {
    val found = mutableMapOf<String, JsonObject>()
    for (match in LONG_TEXT.findAll(html)) {
        val id = match.groupValues[1]
        if (id in found) continue
        // 同じ内容がページに複数あっても、読めた最初の1つでよい
        found[id] = html.unescapedFrom(match.range.last + 1)?.let(::firstObject) ?: continue
    }
    return found
}

private val LONG_TEXT = Regex("""\\"note_tweet_results\\":\{\\"id\\":\\"([^"\\]+)\\",\\"result\\":(?=\{)""")
private val ESCAPE = Regex("""\\(?:x([0-9a-fA-F]{2})|.)""", RegexOption.DOT_MATCHES_ALL)

/** スクリプトの文字列の途中から終わりまでを、元の文字に戻す */
private fun String.unescapedFrom(start: Int): String? {
    var end = start
    while (end < length && this[end] != '"') end += if (this[end] == '\\') 2 else 1
    if (end >= length) return null
    // JSONの文字列にはない書き方（\x3C や \'）だけ、読める形に直す
    val json = substring(start, end).replace(ESCAPE) { escape ->
        val hex = escape.groupValues[1]
        if (hex.isNotEmpty()) "\\u00$hex" else if (escape.value == "\\'") "'" else escape.value
    }
    return parse("\"$json\"") { Json.decodeFromString<String>(it) }
}

/** 先頭にあるオブジェクトを1つだけ読む。後ろには別の内容が続いている */
private fun firstObject(text: String): JsonObject? {
    var depth = 0
    var quoted = false
    var i = 0
    while (i < text.length) {
        when (text[i]) {
            '\\' -> i++
            '"' -> quoted = !quoted
            '{' -> if (!quoted) depth++
            '}' -> if (!quoted && --depth == 0) return parse(text.substring(0, i + 1)) { Json.parseToJsonElement(it) as? JsonObject }
        }
        i++
    }
    return null
}

private inline fun <T> parse(text: String, read: (String) -> T?): T? =
    try {
        read(text)
    } catch (_: SerializationException) {
        null
    }

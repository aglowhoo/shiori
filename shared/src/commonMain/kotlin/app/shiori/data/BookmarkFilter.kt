package app.shiori.data

import app.shiori.model.Bookmark
import app.shiori.model.Place

fun List<Bookmark>.inPlace(place: Place): List<Bookmark> = when (place) {
    Place.All -> this
    Place.Unsorted -> filter { it.folderId == null }
    is Place.InFolder -> filter { it.folderId == place.folderId }
}

/** 空白で区切った語をすべて含むものだけを残す */
fun List<Bookmark>.matching(query: String): List<Bookmark> {
    val words = query.foldForSearch().split(' ').map { it.removePrefix("#") }.filter { it.isNotBlank() }
    if (words.isEmpty()) return this
    return filter { b ->
        val text = listOf(b.title, b.url, b.memo, b.description, b.siteName, b.tags.joinToString(" "))
            .joinToString("\n").foldForSearch()
        words.all { it in text }
    }
}

/** 大文字/小文字、全角/半角の英数字、カタカナ/ひらがなの違いをなくす */
internal fun String.foldForSearch(): String = buildString(length) {
    for (c in this@foldForSearch) {
        append(
            when (c) {
                '\u3000' -> ' '
                in '！'..'～' -> c - 0xFEE0
                in 'ァ'..'ヶ' -> c - 0x60
                else -> c
            },
        )
    }
}.lowercase()

/** 使われている順のタグ */
fun List<Bookmark>.tagsByUse(): List<String> =
    flatMap { it.tags }.groupingBy { it }.eachCount()
        .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }

/** 入力をタグ名に整える。「#」と前後の空白を除く */
fun normalizeTag(input: String): String? =
    input.trim().trimStart('#', '＃').trim().take(40).ifEmpty { null }

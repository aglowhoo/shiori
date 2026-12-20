package app.shiori.data

import app.shiori.model.Bookmark

/** ヘッドライン表示の1行に出す、題名と添え書き */
data class Headline(val title: String, val byline: String)

// メモの中の「名前（@ハンドル）」の行。この次の行から、空行までがポストの本文
private val authorLine = Regex("""^.+（@\w{1,15}）$""")

/**
 * Xのポストは題名が「Xユーザーの◯◯さん」で中身が分からないので、メモに入れたポストの本文を題名にし、書いた人を添える。
 * 自分で書いたメモが前にあっても、自動で入れたポストの部分を探す。見つからなければ、ふつうの題名とサイト名
 */
fun Bookmark.headline(): Headline {
    if (tweetId(url) != null) {
        val lines = memo.lines().map { it.trim() }
        val at = lines.indexOfFirst { authorLine.matches(it) }
        if (at >= 0) {
            val body = lines.drop(at + 1).takeWhile { it.isNotEmpty() }.joinToString(" ")
            if (body.isNotEmpty()) return Headline(body, lines[at])
        }
    }
    return Headline(displayTitle, displaySite)
}

package app.shiori.model

/** 端末に保存したページの本文 */
data class Article(
    val blocks: List<ArticleBlock>,
    val savedAt: Long,
    /** 前に読んでいたところ。画面の一番上にあった項目の番号と、そこからのずれ（px） */
    val position: Int,
    val offset: Int,
)

/** 本文の部品。画面には上から順に並べる */
sealed interface ArticleBlock {
    /**
     * 文章のかたまり
     * @property level 見出しの大きさ。1が最も大きく、本文は0
     * @property indent 箇条書きの深さ
     * @property marker 箇条書きの印（・や 1.）
     * @property isTight 前のかたまりから、段落を分けずに改行だけしている
     */
    data class Words(
        val text: RichText,
        val level: Int = 0,
        val indent: Int = 0,
        val marker: String? = null,
        val isQuote: Boolean = false,
        val isCaption: Boolean = false,
        val isTight: Boolean = false,
    ) : ArticleBlock

    data class Code(val text: String) : ArticleBlock

    /** @property file 端末に保存した画像の場所。保存できていなければ null */
    data class Picture(val url: String, val file: String?, val alt: String, val width: Int?, val height: Int?) : ArticleBlock

    /** @property rows 行、マス、マスの中に上から並べる文章と画像。1マスだけの行は、表の幅いっぱいに置く */
    data class Table(val rows: List<List<List<ArticleBlock>>>, val hasHeader: Boolean) : ArticleBlock

    data object Rule : ArticleBlock
}

data class RichText(val text: String, val marks: List<Mark> = emptyList()) {
    /** @property link [Kind.Link] のときの行き先 */
    data class Mark(val kind: Kind, val start: Int, val end: Int, val link: String = "")

    enum class Kind { Bold, Italic, Code, Link }
}

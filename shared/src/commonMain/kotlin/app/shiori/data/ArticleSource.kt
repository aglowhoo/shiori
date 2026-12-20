package app.shiori.data

import app.shiori.model.ArticleBlock

sealed interface ArticleResult {
    /** @property html 本文だけに整えたHTML。画面の作りを変えても読み直せるよう、この形で保存する */
    data class Found(val html: String) : ArticleResult
    /** ページがない、本文と呼べるものがないなど */
    data object Unreadable : ArticleResult
    data object Offline : ArticleResult
}

/** ページから本文を取り出し、画像を端末に残す */
interface ArticleSource {
    suspend fun fetch(id: String, url: String): ArticleResult

    /** 保存したHTMLを、画面に並べる部品に分ける */
    suspend fun parse(id: String, html: String): List<ArticleBlock>

    /** [ids] 以外の画像を端末から消す */
    suspend fun keepOnly(ids: Set<String>)

    /** ほかの端末へ送るため、本文と画像を1つにまとめる */
    suspend fun pack(id: String, html: String): ByteArray = html.encodeToByteArray()

    /** [pack] したものを端末に戻し、本文のHTMLを返す */
    suspend fun unpack(id: String, data: ByteArray): String = data.decodeToString()
}

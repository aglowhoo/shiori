package app.shiori.model

data class Bookmark(
    val id: String,
    val url: String,
    val title: String,
    val description: String,
    val siteName: String,
    val imageUrl: String?,
    /** サムネイルの横÷縦。読み込むまで分からないので、判明した時点で保存する */
    val imageRatio: Float?,
    val iconUrl: String?,
    val siteColor: Int?,
    val memo: String,
    /** ポストの中のURLを保存したときの、元のポスト */
    val sourceUrl: String?,
    val folderId: String?,
    val tags: List<String>,
    val isLoading: Boolean,
    val createdAt: Long,
    /** 本文を端末に保存してあり、ページがなくなっても読める */
    val hasArticle: Boolean = false,
) {
    val displayTitle: String get() = title.ifBlank { displayUrl }
    val displaySite: String get() = siteName.ifBlank { hostOf(url) }
    val displayUrl: String get() = url.substringAfter("://").removePrefix("www.").trimEnd('/')
}

data class Folder(
    val id: String,
    val name: String,
    val colorIndex: Int,
    /** 入っているフォルダ。いちばん外側なら null */
    val parentId: String? = null,
)

/** 一覧の並べ方。名前で保存しているので、変えると設定が初期値に戻る */
enum class CardStyle {
    /** 画像の縦横比に合わせる */
    Natural,

    /** 同じ大きさの長方形にそろえる */
    Uniform,

    /** 画像を出さず、ページのアイコンと題名を1行ずつ並べる */
    Headline,
}

/** 一覧のブックマークを押したときの動き。名前で保存しているので、変えると設定が初期値に戻る */
enum class TapAction {
    /** 詳細を開く。ページは角のボタンから開く */
    Detail,

    /** ページを開く。詳細は角のボタンから開く */
    OpenPage,
}

/** 配色。名前で保存しているので、変えると設定が初期値に戻る */
enum class ThemeMode {
    /** 端末の設定に合わせる */
    System,
    Light,
    Dark,
}

/** 棚で選べる場所 */
sealed interface Place {
    data object All : Place
    data object Unsorted : Place
    data class InFolder(val folderId: String) : Place
}

fun hostOf(url: String): String =
    url.substringAfter("://")
        .substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfter('@')
        .removePrefix("www.")
        .lowercase()

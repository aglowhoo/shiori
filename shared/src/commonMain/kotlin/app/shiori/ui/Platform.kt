package app.shiori.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler

/** 端末の「戻る」操作を受け取る */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** 画面の上下にある時計やボタンの色を、アプリの配色に合わせる */
@Composable
expect fun PlatformSystemBars(dark: Boolean)

/**
 * Googleでログインし、ドライブを使う許可をもらう画面を出す。
 * @param onToken 許可をもらえたときの鍵
 * @param onFailure うまくいかなかったとき。自分で取りやめたときは null
 * @return 画面を出す。この端末で使えなければ null
 */
@Composable
expect fun rememberGoogleSignIn(onToken: (String) -> Unit, onFailure: (String?) -> Unit): (() -> Unit)?

/** ほかのアプリなどでコピーした文章 */
interface CopiedText {
    /** URLが入っていそうか。中身は読まずに調べる。分からなければ null */
    fun hasUrl(): Boolean?

    /** 中身を読む。Android 12以降では、読んだことが端末の表示で知らされる */
    fun read(): String?
}

@Composable
expect fun rememberCopiedText(): CopiedText

/** ページをブラウザや対応アプリで開く。開けるアプリがなければ何もしない */
@Composable
fun rememberOpenPage(): (String) -> Unit {
    val handler = LocalUriHandler.current
    return remember(handler) { { url -> runCatching { handler.openUri(url) } } }
}

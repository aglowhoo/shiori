package app.shiori.android

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import app.shiori.data.PageRenderer
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener

private const val LOAD_MILLIS = 20_000L
/** ページの中の処理が止まっても、次の保存に進めるようにする */
private const val TOTAL_MILLIS = 40_000L
private const val SETTLE_MILLIS = 700L
private const val MAX_CHECKS = 10

/** スクリプトで中身を組み立てるページを、画面に出さないWebViewで組み立てる */
class WebViewRenderer(private val context: Context) : PageRenderer {
    // WebViewは重いので、1枚ずつ使う
    private val turn = Mutex()

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun render(url: String): String? = turn.withLock {
        withContext(Dispatchers.Main) {
            val web = try {
                WebView(context)
            } catch (_: RuntimeException) {
                return@withContext null // WebViewが入っていない、更新中など
            }
            try {
                val loaded = CompletableDeferred<Unit>()
                web.settings.javaScriptEnabled = true
                web.settings.domStorageEnabled = true
                web.settings.blockNetworkImage = true
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        loaded.complete(Unit)
                    }

                    // 重いページで表示用のプロセスが落ちても、アプリは巻き込まない
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean = true
                }
                // 画面の大きさがないと、見えるところだけを組み立てるページが空のままになる
                web.layout(0, 0, 1080, 4000)
                web.loadUrl(url)
                withTimeoutOrNull(TOTAL_MILLIS) {
                    withTimeoutOrNull(LOAD_MILLIS) { loaded.await() }
                    web.waitUntilSettled()
                    web.evaluate("document.documentElement.outerHTML")
                }
            } finally {
                web.destroy()
            }
        }
    }

    /** 読み込みが終わってからも中身が増えることがあるので、文章の量が変わらなくなるまで待つ */
    private suspend fun WebView.waitUntilSettled() {
        var before = -1
        repeat(MAX_CHECKS) {
            delay(SETTLE_MILLIS)
            val length = evaluate("String(document.body ? document.body.innerText.length : 0)")?.toIntOrNull() ?: 0
            if (length > 0 && length == before) return
            before = length
        }
    }

    private suspend fun WebView.evaluate(script: String): String? = suspendCancellableCoroutine { next ->
        evaluateJavascript(script) { json -> next.resume(JSONTokener(json).nextValue() as? String) }
    }
}

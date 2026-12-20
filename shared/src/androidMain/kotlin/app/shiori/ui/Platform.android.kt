package app.shiori.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.shiori.sync.driveAuthorization
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.shiori.data.extractUrl

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

@Composable
actual fun PlatformSystemBars(dark: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    LaunchedEffect(activity, dark) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            // ボタン操作の端末でボタンが読めるように敷く色。enableEdgeToEdgeの初期値と同じ
            navigationBarStyle = SystemBarStyle.auto(Color.argb(0xe6, 0xff, 0xff, 0xff), Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
        )
    }
}

@Composable
actual fun rememberGoogleSignIn(onToken: (String) -> Unit, onFailure: (String?) -> Unit): (() -> Unit)? {
    val activity = LocalActivity.current ?: return null
    val client = remember(activity) { Identity.getAuthorizationClient(activity) }
    val token by rememberUpdatedState(onToken)
    val failure by rememberUpdatedState(onFailure)
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult failure(null)
        runCatching { client.getAuthorizationResultFromIntent(result.data) }
            .onSuccess { granted -> granted.accessToken?.let(token) ?: failure("ドライブを使う許可をもらえませんでした") }
            .onFailure { failure(signInMessage(it)) }
    }
    return remember(client, consent) {
        {
            client.authorize(driveAuthorization(account = null))
                .addOnSuccessListener { result ->
                    val pending = result.pendingIntent
                    when {
                        result.hasResolution() && pending != null ->
                            consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                        else -> result.accessToken?.let(token) ?: failure("ドライブを使う許可をもらえませんでした")
                    }
                }
                .addOnFailureListener { failure(signInMessage(it)) }
        }
    }
}

private fun signInMessage(e: Throwable): String = when ((e as? ApiException)?.statusCode) {
    CommonStatusCodes.NETWORK_ERROR -> "インターネットにつながっていません"
    CommonStatusCodes.CANCELED -> "ログインを取りやめました"
    else -> "ログインできませんでした（${(e as? ApiException)?.statusCode ?: e.javaClass.simpleName}）"
}

@Composable
actual fun rememberCopiedText(): CopiedText {
    val context = LocalContext.current.applicationContext
    return remember(context) { AndroidCopiedText(context) }
}

private class AndroidCopiedText(private val context: Context) : CopiedText {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    override fun hasUrl(): Boolean? {
        val description = clipboard.primaryClipDescription ?: return false
        if (!description.hasMimeType("text/*")) return false
        // 古いAndroidでは読んでも知らされないので、中身で判断する
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return read()?.let(::extractUrl) != null
        if (description.classificationStatus != ClipDescription.CLASSIFICATION_COMPLETE) return null
        return description.getConfidenceScore(TextClassifier.TYPE_URL) > 0f
    }

    override fun read(): String? = runCatching { clipboard.primaryClip }.getOrNull()
        ?.takeIf { it.itemCount > 0 }
        ?.let { clip: ClipData -> clip.getItemAt(0).coerceToText(context)?.toString() }
}

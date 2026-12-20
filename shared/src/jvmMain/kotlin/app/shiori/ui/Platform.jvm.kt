package app.shiori.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.shiori.data.extractUrl
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

// デスクトップ版を作るときにEscキーへ割り当てる
@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

@Composable
actual fun PlatformSystemBars(dark: Boolean) = Unit

// デスクトップ版を作るときに、ブラウザでログインする形で用意する
@Composable
actual fun rememberGoogleSignIn(onToken: (String) -> Unit, onFailure: (String?) -> Unit): (() -> Unit)? = null

@Composable
actual fun rememberCopiedText(): CopiedText = remember {
    object : CopiedText {
        override fun hasUrl(): Boolean = read()?.let(::extractUrl) != null
        override fun read(): String? =
            runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull()
    }
}

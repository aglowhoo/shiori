package app.shiori.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shiori.model.ThemeMode
import app.shiori.ui.SavePanel
import app.shiori.ui.ShioriTheme

class ShareActivity : ComponentActivity() {
    private var shared by mutableStateOf(Intent())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        shared = intent
        val container = (application as ShioriApplication).container
        setContent {
            val theme by container.settings.theme.collectAsStateWithLifecycle(ThemeMode.System)
            ShioriTheme(theme) {
                val text = shared.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                key(text) {
                    SavePanel(
                        container = container,
                        subject = shared.getStringExtra(Intent.EXTRA_SUBJECT),
                        text = text,
                        onClose = ::finish,
                    )
                }
            }
        }
    }

    /** パネルが閉じる前に次の共有が来たら、中身を差し替える */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shared = intent
    }
}

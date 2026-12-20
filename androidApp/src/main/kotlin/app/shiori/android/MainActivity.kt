package app.shiori.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shiori.ui.ShioriApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 時計などの色は、配色が決まってからShioriThemeが合わせる
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as ShioriApplication).container
        setContent { ShioriApp(container) }
    }
}

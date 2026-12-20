package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * アプリに入っているものと、そのライセンス文（androidApp の assets/licenses）。ライブラリを足したらここにも足す。
 * @property file ライセンス文。null なら、載せる文はない
 */
private enum class License(val title: String, val about: String, val file: String?) {
    APACHE(
        "Jetpack Compose・Compose Multiplatform・AndroidX・Kotlin・Coil・OkHttp・Readability4J など",
        "ライブラリ。Apache License 2.0",
        "Apache-2.0.txt",
    ),
    JSOUP("jsoup", "ライブラリ。MIT License", "jsoup-MIT.txt"),
    SLF4J("SLF4J", "ライブラリ。MIT License", "slf4j-MIT.txt"),
    PROTOBUF("Protocol Buffers", "ライブラリ。BSD 3-Clause License", "protobuf-BSD-3-Clause.txt"),
    SQLITE("SQLite", "データベース。パブリックドメイン", null),
    PLAY_SERVICES("Google Play 開発者サービス", "Googleでのログイン。Android Software Development Kit License", null),
}

/** 設定から開く、ライセンスの画面 */
@Composable
fun LicensesScreen(read: (String) -> String, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(start = 8.dp, end = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(ShioriIcons.Back, "戻る", tint = colors.onBackground) }
            Text("ライセンス", style = type.headlineLarge, color = colors.onBackground)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .widthIn(max = 560.dp).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            License.entries.forEach { license ->
                val text = remember(license) { license.file?.let(read)?.trim('\n') }
                Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp)).padding(16.dp)) {
                    Text(license.title, style = type.titleSmall, color = colors.onSurface)
                    Text(license.about, Modifier.padding(top = 4.dp), style = type.bodySmall, color = colors.onSurfaceVariant)
                    if (text != null) {
                        Spacer(Modifier.height(10.dp))
                        Text(text, fontSize = 10.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

package app.shiori.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.shiori.model.ThemeMode

// 地は月白、文字は濃藍。鮮やかな色はフォルダの栞だけに使う
private val Geppaku = Color(0xFFE9EFF6)
val Koiai = Color(0xFF14213A)
private val Akane = Color(0xFFC02C3A)

/** 差し色の紅。今いる場所を示す紐にだけ使う（アプリアイコンの紐に合わせた色） */
val Kurenai = Color(0xFFE8394F)

/** 紐の奥に重なる端の色 */
val KurenaiShade = Color(0xFFB3283E)

internal val Light = lightColorScheme(
    primary = Koiai,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3DFEE),
    onPrimaryContainer = Koiai,
    secondaryContainer = Color(0xFFD3DFEE),
    onSecondaryContainer = Koiai,
    background = Geppaku,
    onBackground = Koiai,
    surface = Color.White,
    onSurface = Koiai,
    surfaceVariant = Color(0xFFD9E3EF),
    onSurfaceVariant = Color(0xFF526079),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFD9E3EF),
    outline = Color(0xFF8593AB),
    outlineVariant = Color(0xFFC6D2E1),
    inverseSurface = Koiai,
    inverseOnSurface = Geppaku,
    inversePrimary = Color(0xFFF5B32E),
    error = Akane,
)

internal val Dark = darkColorScheme(
    primary = Color(0xFFE8EFF9),
    onPrimary = Koiai,
    primaryContainer = Color(0xFF2C3D5F),
    onPrimaryContainer = Color(0xFFE8EFF9),
    secondaryContainer = Color(0xFF2C3D5F),
    onSecondaryContainer = Color(0xFFE8EFF9),
    background = Color(0xFF0F182B),
    onBackground = Color(0xFFE8EFF9),
    surface = Color(0xFF203050),
    onSurface = Color(0xFFE8EFF9),
    surfaceVariant = Color(0xFF2D3F63),
    onSurfaceVariant = Color(0xFF9FAEC8),
    surfaceContainerLowest = Color(0xFF203050),
    surfaceContainerLow = Color(0xFF203050),
    surfaceContainer = Color(0xFF203050),
    surfaceContainerHigh = Color(0xFF203050),
    surfaceContainerHighest = Color(0xFF2D3F63),
    outline = Color(0xFF6E7E9B),
    outlineVariant = Color(0xFF31415F),
    inverseSurface = Color(0xFFE8EFF9),
    inverseOnSurface = Koiai,
    inversePrimary = Color(0xFF8A5A00),
    error = Color(0xFFFF8A94),
)

private val ShioriType = Typography().run {
    copy(
        headlineLarge = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.01).em),
        headlineSmall = TextStyle(fontSize = 23.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold),
        titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
        titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 27.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
        bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
        labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold),
        labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
    )
}

/** フォルダの色。保存されるのは並び順の番号なので、途中に挿入せず末尾に足すこと */
val FolderColors = listOf(
    Color(0xFFC02C3A), // 茜
    Color(0xFFF5B32E), // 山吹
    Color(0xFF3FA37A), // 若竹
    Color(0xFF2672C4), // 露草
    Color(0xFF7E62B8), // 藤
    Color(0xFFEE8FA8), // 桃
    Color(0xFF2B4C7E), // 藍
    Color(0xFF7D6A55), // 胡桃
)
val FolderColorNames = listOf("茜", "山吹", "若竹", "露草", "藤", "桃", "藍", "胡桃")

fun folderColor(index: Int): Color = FolderColors[index.mod(FolderColors.size)]

/** 背景色の上で読みやすいほうの文字色 */
fun contentOn(background: Color): Color {
    fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }
    return if (contrast(Color.White, background) >= contrast(Koiai, background)) Color.White else Koiai
}

@Composable
fun ShioriTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    PlatformSystemBars(dark)
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = ShioriType,
        content = content,
    )
}

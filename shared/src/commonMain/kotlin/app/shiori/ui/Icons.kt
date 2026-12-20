package app.shiori.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** 線の太さをそろえた、アプリ専用のアイコン */
object ShioriIcons {
    val Search = icon("Search", "M11,4 a7,7 0 1,0 0.01,0 Z M16.2,16.2 L20.5,20.5")
    val Plus = icon("Plus", "M12,5 V19 M5,12 H19")
    val Close = icon("Close", "M6,6 L18,18 M18,6 L6,18")
    val Back = icon("Back", "M20,12 H4.5 M11,5.5 L4.5,12 L11,18.5")
    val Trash = icon("Trash", "M4,7 H20 M9.5,7 V4 H14.5 V7 M6,7 L7,20 H17 L18,7 M10.2,11 V16 M13.8,11 V16")
    val Edit = icon("Edit", "M4.5,19.5 L5.5,15.2 L16,4.7 L19.3,8 L8.8,18.5 Z M13.6,7.1 L16.9,10.4")
    val OpenPage = icon("OpenPage", "M14,4.5 H19.5 V10 M19.5,4.5 L11,13 M9.5,5.5 H4.5 V19.5 H18.5 V14.5")
    val Refresh = icon("Refresh", "M19.5,12 A7.5,7.5 0 1,1 17.2,6.6 L19.5,8.8 M19.5,4 V8.8 H14.7")
    val Tune = icon("Tune", "M4,8 H11 M17,8 H20 M14,5 a3,3 0 1,0 0.01,0 Z M4,16 H7 M13,16 H20 M10,13 a3,3 0 1,0 0.01,0 Z")
    val Keep = icon("Keep", "M12,4 V14.5 M7.2,10 L12,14.8 L16.8,10 M4.5,19.5 H19.5")
    val Read = icon("Read", "M5,5.5 H19 M5,10 H19 M5,14.5 H19 M5,19 H13")
    val Check = icon("Check", "M5,12.5 L10,17.5 L19.5,7")
    val Info = icon("Info", "M12,3.5 a8.5,8.5 0 1,0 0.01,0 Z M12,11 V16.5 M12,7.6 V7.7")

    private fun icon(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}

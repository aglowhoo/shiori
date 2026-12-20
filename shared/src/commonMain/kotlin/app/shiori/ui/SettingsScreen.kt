package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.model.CardStyle
import app.shiori.model.TapAction
import app.shiori.model.ThemeMode

@Composable
fun SettingsScreen(
    cardStyle: CardStyle,
    onCardStyle: (CardStyle) -> Unit,
    tapAction: TapAction,
    onTapAction: (TapAction) -> Unit,
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    sync: (@Composable () -> Unit)?,
    onLicenses: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(start = 8.dp, end = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(ShioriIcons.Back, "戻る", tint = colors.onBackground) }
            Text("設定", style = type.headlineLarge, color = colors.onBackground)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .widthIn(max = 560.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text("一覧の並べ方", style = type.titleMedium, color = colors.onBackground)
            Row(
                Modifier.padding(top = 12.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StyleOption("画像に合わせる", cardStyle == CardStyle.Natural, { onCardStyle(CardStyle.Natural) }) {
                    PreviewColumn(1.15f, 1.95f)
                    PreviewColumn(1.95f, 1.15f)
                }
                StyleOption("同じ形にそろえる", cardStyle == CardStyle.Uniform, { onCardStyle(CardStyle.Uniform) }) {
                    PreviewColumn(UNIFORM_RATIO, UNIFORM_RATIO, UNIFORM_RATIO)
                    PreviewColumn(UNIFORM_RATIO, UNIFORM_RATIO, UNIFORM_RATIO)
                }
                StyleOption("ヘッドライン", cardStyle == CardStyle.Headline, { onCardStyle(CardStyle.Headline) }) {
                    PreviewHeadlines()
                }
            }
            Text(
                when (cardStyle) {
                    CardStyle.Natural -> "画像を元の縦横比に近い形で見せます。メモも一覧に表示します。"
                    CardStyle.Uniform -> "画像を横長の長方形にそろえ、題名を2行までにします。メモは詳細画面で読めます。"
                    CardStyle.Headline -> "画像を出さず、ページのアイコンと題名を1列に並べます。Xのポストは本文を題名の代わりに出します。"
                },
                Modifier.padding(top = 14.dp),
                style = type.bodyMedium,
                color = colors.onSurfaceVariant,
            )

            Text("ブックマークを押したとき", Modifier.padding(top = 34.dp), style = type.titleMedium, color = colors.onBackground)
            Row(
                Modifier.padding(top = 12.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TapOption("詳細を見る", ShioriIcons.OpenPage, tapAction == TapAction.Detail) { onTapAction(TapAction.Detail) }
                TapOption("ページを開く", ShioriIcons.Info, tapAction == TapAction.OpenPage) { onTapAction(TapAction.OpenPage) }
            }
            Text(
                when (tapAction) {
                    TapAction.Detail -> "ブックマークを押すと、メモやタグを書ける詳細を開きます。ページは ↗ のボタンで開きます。"
                    TapAction.OpenPage -> "ブックマークを押すと、ブラウザやアプリでページを開きます。詳細は ⓘ のボタンで開きます。"
                },
                Modifier.padding(top = 14.dp),
                style = type.bodyMedium,
                color = colors.onSurfaceVariant,
            )

            Text("配色", Modifier.padding(top = 34.dp), style = type.titleMedium, color = colors.onBackground)
            Row(
                Modifier.padding(top = 12.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeOption("端末に合わせる", theme == ThemeMode.System, Light, Dark) { onTheme(ThemeMode.System) }
                ThemeOption("ライト", theme == ThemeMode.Light, Light) { onTheme(ThemeMode.Light) }
                ThemeOption("ダーク", theme == ThemeMode.Dark, Dark) { onTheme(ThemeMode.Dark) }
            }

            if (sync != null) {
                Text("同期", Modifier.padding(top = 34.dp), style = type.titleMedium, color = colors.onBackground)
                sync()
            }

            Text("ライセンス", Modifier.padding(top = 34.dp), style = type.titleMedium, color = colors.onBackground)
            Text(
                "使っているライブラリのライセンスを表示します",
                Modifier.padding(top = 12.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(colors.surface).clickable(onClick = onLicenses).padding(16.dp),
                style = type.bodyMedium,
                color = colors.onSurface,
            )
        }
    }
}

/** 配色の小さな見本。[schemes] を左右に分けて並べる */
@Composable
private fun RowScope.ThemeOption(label: String, selected: Boolean, vararg schemes: ColorScheme, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.weight(1f).clip(shape)
            .background(colors.surface)
            .border(2.dp, if (selected) colors.primary else colors.surface, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(6.dp))
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp)),
        ) {
            schemes.forEach { scheme ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().background(scheme.background).padding(start = 8.dp, end = 8.dp, top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.fillMaxWidth(0.7f).height(5.dp).background(scheme.onBackground, RoundedCornerShape(2.dp)))
                    Box(Modifier.fillMaxWidth().height(22.dp).background(scheme.surface, RoundedCornerShape(3.dp)))
                    Spacer(Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf(scheme.surface, folderColor(1), folderColor(3)).forEach {
                            Box(Modifier.weight(1f).height(16.dp).clip(SlipShape(cut = 3.dp, hole = 1.dp, holeTop = 2.dp)).background(it))
                        }
                    }
                }
            }
        }
        Text(
            label,
            Modifier.fillMaxWidth().padding(top = 10.dp),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
        )
    }
}

/** 並べ方の小さな見本。選ぶと枠が付く */
@Composable
private fun RowScope.StyleOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    preview: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.weight(1f).clip(shape)
            .background(colors.surface)
            .border(2.dp, if (selected) colors.primary else colors.surface, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(4.dp)),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) { preview() }
        OptionLabel(label)
    }
}

@Composable
private fun OptionLabel(label: String) {
    Text(
        label,
        Modifier.fillMaxWidth().padding(top = 10.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
    )
}

/** ヘッドラインの見本。アイコンの四角と、題名とサイト名の線 */
@Composable
private fun RowScope.PreviewHeadlines() {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        repeat(5) { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).background(colors.outline, RoundedCornerShape(3.dp)))
                Column(Modifier.padding(start = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.95f else 0.8f).height(4.dp).background(colors.outline, RoundedCornerShape(2.dp)))
                    Box(Modifier.fillMaxWidth(0.5f).height(3.dp).background(colors.outlineVariant, RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

/** 押したときの動きの見本。カードの角に、押したときにしないほうのボタンが乗る */
@Composable
private fun RowScope.TapOption(label: String, cornerIcon: ImageVector, selected: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.weight(1f).clip(shape)
            .background(colors.surface)
            .border(2.dp, if (selected) colors.primary else colors.surface, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2.4f)) {
            Box(Modifier.fillMaxSize().clip(CutCornerCover(22.dp)).background(colors.outline))
            Icon(cornerIcon, null, Modifier.padding(2.dp).size(13.dp), tint = colors.onSurface)
        }
        OptionLabel(label)
    }
}

@Composable
private fun RowScope.PreviewColumn(vararg ratios: Float) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ratios.forEach { ratio ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(colors.outline, RoundedCornerShape(3.dp)))
                Box(Modifier.fillMaxWidth(0.75f).height(4.dp).background(colors.outlineVariant, RoundedCornerShape(2.dp)))
            }
        }
    }
}

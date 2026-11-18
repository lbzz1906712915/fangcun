package com.lbzz.guard.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * 守护 App 的 Compose 主题（深/浅两套）。
 *
 * 颜色一律经过 [FathomColors]，页面里不许写 Color(0xFF…) 十六进制：两套主题切换
 * 靠的就是这一层取色。默认深色（原始配色，照抄 res/values/colors.xml），
 * 浅色是 2026-11-14 用户要求加的第二套，语义位一一对应：
 * `White` 是「正文前景色」不是字面白色，浅色里它必须是深墨色。
 */
private class FathomPalette(
    val bg: Color,
    val panel: Color,
    val panelDark: Color,
    val card: Color,
    val cardInner: Color,
    val border: Color,
    val borderSoft: Color,
    val white: Color,
    val fgSoft: Color,
    val muted: Color,
    val mutedDim: Color,
    val accent: Color,
    val accentHi: Color,
    val accentSoft: Color,
    val accentInk: Color,
    val purple: Color,
    val purpleSoft: Color,
    val green: Color,
    val greenSoft: Color,
    val greenInk: Color,
    val red: Color,
    val redSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val track: Color,
    val heatIce: Color,
    val heatCold: Color,
    val heatCool: Color,
    val heatWarm: Color,
    val heatHot: Color,
    val heatBoil: Color,
)

private val DarkPalette = FathomPalette(
    bg = Color(0xFF000000),
    panel = Color(0xFF1A1A1A),
    panelDark = Color(0xFF111111),
    card = Color(0xFF1E1E1E),
    cardInner = Color(0xFF151515),
    border = Color(0xFF333333),
    borderSoft = Color(0x8C333333),
    white = Color(0xFFEAF0F6),
    fgSoft = Color(0xFFC6D2DC),
    muted = Color(0xFF91A2AF),
    mutedDim = Color(0xFF748A9A),
    accent = Color(0xFF83C9F4),
    accentHi = Color(0xFFA6DBF8),
    accentSoft = Color(0x2483C9F4),
    accentInk = Color(0xFF04121D),
    purple = Color(0xFFC5A0F5),
    purpleSoft = Color(0x24C5A0F5),
    green = Color(0xFF70DEA7),
    greenSoft = Color(0x2170DEA7),
    greenInk = Color(0xFF05130D),
    red = Color(0xFFF06A75),
    redSoft = Color(0x21F06A75),
    amber = Color(0xFFE5BD71),
    amberSoft = Color(0x1FE5BD71),
    track = Color(0xFF242424),
    // 接口热度六档（冰点→沸点，股市口径）：照抄旧外壳 heatStops，蓝→红渐次
    heatIce = Color(0xFF2B4C8C),
    heatCold = Color(0xFF3D7EF4),
    heatCool = Color(0xFF83C9F4),
    heatWarm = Color(0xFFE5BD71),
    heatHot = Color(0xFFF08A5F),
    heatBoil = Color(0xFFF06A75),
)

/** 浅色版：柔和的米灰纸面（不是纯白，2026-11-14 用户嫌纯白扎眼），字墨，强调色压深。
 *  语义位与深色一一对应；底与卡面差一档，靠层次区分而不是描边。 */
private val LightPalette = FathomPalette(
    bg = Color(0xFFEDEBE6),
    panel = Color(0xFFF7F5F1),
    panelDark = Color(0xFFE3E0DA),
    card = Color(0xFFF7F5F1),
    cardInner = Color(0xFFE9E6E0),
    border = Color(0xFFDAD6CE),
    borderSoft = Color(0x8CDAD6CE),
    white = Color(0xFF121719),
    fgSoft = Color(0xFF3C4753),
    muted = Color(0xFF5C6A77),
    mutedDim = Color(0xFF6B7986),
    // 强调色兼作文本色，浅底上要过 4.5:1
    accent = Color(0xFF18669A),
    accentHi = Color(0xFF14567C),
    accentSoft = Color(0x1A18669A),
    accentInk = Color(0xFFFFFFFF),
    purple = Color(0xFF7B4FC0),
    purpleSoft = Color(0x1A7B4FC0),
    green = Color(0xFF1B8A5A),
    greenSoft = Color(0x1A1B8A5A),
    greenInk = Color(0xFFFFFFFF),
    red = Color(0xFFC2404C),
    redSoft = Color(0x1AC2404C),
    amber = Color(0xFFA6761B),
    amberSoft = Color(0x1AA6761B),
    track = Color(0xFFE0DCD5),
    heatIce = Color(0xFF2B4C8C),
    heatCold = Color(0xFF2A6FD6),
    heatCool = Color(0xFF4FA8DE),
    heatWarm = Color(0xFFC89433),
    heatHot = Color(0xFFDE6B3C),
    heatBoil = Color(0xFFC2404C),
)

/**
 * 当前主题。Compose 侧读 [dark] 会订阅重组；原生 View / WebView 取的是创建时的颜色，
 * 所以切换主题要重建 Activity（与字号同一套口径）。
 */
object FathomThemeState {
    var dark by mutableStateOf(true)
        private set

    fun applyDark(value: Boolean) {
        if (dark == value) return
        dark = value
    }
}

private val Palette: FathomPalette
    get() = if (FathomThemeState.dark) DarkPalette else LightPalette

/**
 * 取色入口。属性是 getter 而不是常量：切主题后所有调用点自动拿到新配色。
 */
object FathomColors {
    val Bg: Color get() = Palette.bg
    val Panel: Color get() = Palette.panel
    val PanelDark: Color get() = Palette.panelDark
    val Card: Color get() = Palette.card
    val CardInner: Color get() = Palette.cardInner
    val Border: Color get() = Palette.border
    val BorderSoft: Color get() = Palette.borderSoft
    val White: Color get() = Palette.white
    val FgSoft: Color get() = Palette.fgSoft
    val Muted: Color get() = Palette.muted
    val MutedDim: Color get() = Palette.mutedDim
    val Accent: Color get() = Palette.accent
    val AccentHi: Color get() = Palette.accentHi
    val AccentSoft: Color get() = Palette.accentSoft
    val AccentInk: Color get() = Palette.accentInk
    val Purple: Color get() = Palette.purple
    val PurpleSoft: Color get() = Palette.purpleSoft
    val Green: Color get() = Palette.green
    val GreenSoft: Color get() = Palette.greenSoft
    val GreenInk: Color get() = Palette.greenInk
    val Red: Color get() = Palette.red
    val RedSoft: Color get() = Palette.redSoft
    val Amber: Color get() = Palette.amber
    val AmberSoft: Color get() = Palette.amberSoft
    val Track: Color get() = Palette.track
    val HeatIce: Color get() = Palette.heatIce
    val HeatCold: Color get() = Palette.heatCold
    val HeatCool: Color get() = Palette.heatCool
    val HeatWarm: Color get() = Palette.heatWarm
    val HeatHot: Color get() = Palette.heatHot
    val HeatBoil: Color get() = Palette.heatBoil
}

private val DarkColorScheme = darkColorScheme(
    primary = DarkPalette.accent,
    onPrimary = DarkPalette.accentInk,
    primaryContainer = DarkPalette.accentSoft,
    onPrimaryContainer = DarkPalette.accentHi,
    secondary = DarkPalette.purple,
    onSecondary = Color(0xFF12081F),
    secondaryContainer = DarkPalette.purpleSoft,
    onSecondaryContainer = DarkPalette.purple,
    tertiary = DarkPalette.green,
    onTertiary = DarkPalette.greenInk,
    background = DarkPalette.bg,
    onBackground = DarkPalette.white,
    surface = DarkPalette.panel,
    onSurface = DarkPalette.white,
    surfaceVariant = DarkPalette.card,
    onSurfaceVariant = DarkPalette.fgSoft,
    surfaceContainer = DarkPalette.panelDark,
    surfaceContainerHigh = DarkPalette.card,
    outline = DarkPalette.border,
    outlineVariant = DarkPalette.borderSoft,
    error = DarkPalette.red,
    onError = Color(0xFF1D0407),
    scrim = Color(0xCC000000),
)

private val LightColorScheme = lightColorScheme(
    primary = LightPalette.accent,
    onPrimary = LightPalette.accentInk,
    primaryContainer = LightPalette.accentSoft,
    onPrimaryContainer = LightPalette.accentHi,
    secondary = LightPalette.purple,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = LightPalette.purpleSoft,
    onSecondaryContainer = LightPalette.purple,
    tertiary = LightPalette.green,
    onTertiary = LightPalette.greenInk,
    background = LightPalette.bg,
    onBackground = LightPalette.white,
    surface = LightPalette.panel,
    onSurface = LightPalette.white,
    surfaceVariant = LightPalette.card,
    onSurfaceVariant = LightPalette.fgSoft,
    surfaceContainer = LightPalette.panelDark,
    surfaceContainerHigh = LightPalette.card,
    outline = LightPalette.border,
    outlineVariant = LightPalette.borderSoft,
    error = LightPalette.red,
    onError = Color(0xFFFFFFFF),
    scrim = Color(0x66000000),
)

/**
 * 当前界面字体族：默认 Inter，字体页可以整 App 换成系统字体 / 衬线 / 等宽。
 *
 * 只有字族跟着走，字号、字重、行高仍由 [fathomTypography] 定死，页面照旧只认 typography。
 */
val LocalFathomFontFamily = androidx.compose.runtime.staticCompositionLocalOf { FathomFonts.Sans }

/** 字号比 Material 默认紧一档：App 是信息密度型界面，不是消费类大字号。
 *  字体与字距照 OpenCode：Inter + 轻微负字距，行距偏松。字号全部取 [FathomText]，页面不许再写字面量。 */
private fun fathomTypography(family: androidx.compose.ui.text.font.FontFamily) = Typography(
    headlineSmall = TextStyle(fontFamily = family, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = FathomText.trackingTight.em),
    titleLarge = TextStyle(fontFamily = family, fontSize = FathomText.section.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, letterSpacing = FathomText.trackingTight.em),
    titleMedium = TextStyle(fontFamily = family, fontSize = FathomText.page.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, letterSpacing = FathomText.trackingTight.em),
    titleSmall = TextStyle(fontFamily = family, fontSize = FathomText.body.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = FathomText.trackingTight.em),
    bodyLarge = TextStyle(fontFamily = family, fontSize = FathomText.page.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, letterSpacing = FathomText.trackingTight.em),
    bodyMedium = TextStyle(fontFamily = family, fontSize = FathomText.body.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = FathomText.trackingTight.em),
    bodySmall = TextStyle(fontFamily = family, fontSize = FathomText.caption.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, letterSpacing = -0.005.em),
    labelLarge = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = FathomText.trackingTight.em),
    labelMedium = TextStyle(fontFamily = family, fontSize = FathomText.caption.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = FathomText.trackingTight.em),
    labelSmall = TextStyle(fontFamily = family, fontSize = FathomText.micro.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = -0.005.em),
)

@Composable
fun FathomTheme(content: @Composable () -> Unit) {
    val family = LocalFathomFontFamily.current
    val typography = androidx.compose.runtime.remember(family) { fathomTypography(family) }
    MaterialTheme(
        colorScheme = if (FathomThemeState.dark) DarkColorScheme else LightColorScheme,
        typography = typography,
        content = content,
    )
}

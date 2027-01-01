package com.mobilegh.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ProjectColor
import com.mobilegh.data.AccentStyle
import com.mobilegh.data.Session

/** GitHub Primer 设计令牌 */
@Immutable
data class GhColors(
    val dark: Boolean,
    val canvas: Color,
    val canvasSubtle: Color,
    val canvasInset: Color,
    val border: Color,
    val borderMuted: Color,
    val fg: Color,
    val fgMuted: Color,
    val accent: Color,
    val accentSubtle: Color,
    val success: Color,
    val successSubtle: Color,
    val danger: Color,
    val dangerSubtle: Color,
    val done: Color,
    val doneSubtle: Color,
    val attention: Color,
    val attentionSubtle: Color,
    val star: Color,
    val severe: Color,
    val severeSubtle: Color,
    val sponsors: Color,
    val sponsorsSubtle: Color,
    val folder: Color,
    val neutralMuted: Color,
    val btnPrimary: Color,
    val btnBg: Color,
    val header: Color,
    val diffAdd: Color,
    val diffAddWord: Color,
    val diffDel: Color,
    val diffDelWord: Color,
    val diffHunk: Color,
    val heat: List<Color>,
) {
    val selectedTab: Color get() = if (dark) fg else Color.Black

    /** 骨架屏底色（Primer skeletonLoader-bgColor） */
    val skeleton: Color get() = if (dark) Color(0x33656C76) else Color(0x1A818B98)

    /**
     * 前景语义色对应的实心底色（Primer 的 *-emphasis）：状态徽章、图标方块这类「色块 + 白字」使用。
     * 深色模式的前景色偏亮，直接铺成色块会刺眼，也压不住白色图标。未收录的颜色（如自定义主题色）原样返回。
     */
    fun emphasis(color: Color): Color = when (color) {
        fgMuted -> if (dark) Color(0xFF656C76) else Color(0xFF59636E)
        success -> if (dark) Color(0xFF238636) else Color(0xFF1F883D)
        danger -> if (dark) Color(0xFFDA3633) else Color(0xFFCF222E)
        done -> if (dark) Color(0xFF8957E5) else Color(0xFF8250DF)
        attention, star -> if (dark) Color(0xFF9E6A03) else Color(0xFF9A6700)
        severe -> if (dark) Color(0xFFBD561D) else Color(0xFFBC4C00)
        sponsors -> if (dark) Color(0xFFBF4B8A) else Color(0xFFBF3989)
        DarkGh.accent -> Color(0xFF1F6FEB)
        else -> color
    }

    /** 色块上的图标和文字：绝大多数为白色，浅色的自定义主题色上改用深色以保证对比度 */
    fun onEmphasis(background: Color): Color =
        if (background.luminance() > 0.36f) Color(0xFF1F2328) else Color.White
}

val LightGh = GhColors(
    dark = false,
    canvas = Color(0xFFFFFFFF),
    canvasSubtle = Color(0xFFF6F8FA),
    canvasInset = Color(0xFFF6F8FA),
    border = Color(0xFFD1D9E0),
    borderMuted = Color(0xFFD8DEE4),
    fg = Color(0xFF1F2328),
    fgMuted = Color(0xFF59636E),
    accent = Color(0xFF0969DA),
    accentSubtle = Color(0xFFDDF4FF),
    success = Color(0xFF1A7F37),
    successSubtle = Color(0xFFDAFBE1),
    danger = Color(0xFFD1242F),
    dangerSubtle = Color(0xFFFFEBE9),
    done = Color(0xFF8250DF),
    doneSubtle = Color(0xFFFBEFFF),
    attention = Color(0xFF9A6700),
    attentionSubtle = Color(0xFFFFF8C5),
    star = Color(0xFFBF8700),
    severe = Color(0xFFBC4C00),
    severeSubtle = Color(0xFFFFF1E5),
    sponsors = Color(0xFFBF3989),
    sponsorsSubtle = Color(0xFFFFEFF7),
    folder = Color(0xFF54AEFF),
    neutralMuted = Color(0x33AFB8C1),
    btnPrimary = Color(0xFF1F883D),
    btnBg = Color(0xFFF6F8FA),
    header = Color(0xFFF6F8FA),
    diffAdd = Color(0xFFDAFBE1),
    diffAddWord = Color(0xFFACEEBB),
    diffDel = Color(0xFFFFEBE9),
    diffDelWord = Color(0xFFFFCECB),
    diffHunk = Color(0xFFDDF4FF),
    heat = listOf(Color(0xFFEFF2F5), Color(0xFFACEEBB), Color(0xFF4AC26B), Color(0xFF2DA44E), Color(0xFF116329)),
)

val DarkGh = GhColors(
    dark = true,
    canvas = Color(0xFF0D1117),
    canvasSubtle = Color(0xFF151B23),
    canvasInset = Color(0xFF010409),
    border = Color(0xFF3D444D),
    borderMuted = Color(0xFF2F3742),
    fg = Color(0xFFF0F6FC),
    fgMuted = Color(0xFF9198A1),
    accent = Color(0xFF4493F8),
    accentSubtle = Color(0x1A388BFD),
    success = Color(0xFF3FB950),
    successSubtle = Color(0x262EA043),
    danger = Color(0xFFF85149),
    dangerSubtle = Color(0x1AF85149),
    done = Color(0xFFAB7DF8),
    doneSubtle = Color(0x26AB7DF8),
    attention = Color(0xFFD29922),
    attentionSubtle = Color(0x26BB8009),
    star = Color(0xFFE3B341),
    severe = Color(0xFFDB6D28),
    severeSubtle = Color(0x1ADB6D28),
    sponsors = Color(0xFFDB61A2),
    sponsorsSubtle = Color(0x1ADB61A2),
    folder = Color(0xFF7D8590),
    neutralMuted = Color(0x66656C76),
    btnPrimary = Color(0xFF238636),
    btnBg = Color(0xFF212830),
    header = Color(0xFF010409),
    diffAdd = Color(0x262EA043),
    diffAddWord = Color(0x662EA043),
    diffDel = Color(0x1AF85149),
    diffDelWord = Color(0x66F85149),
    diffHunk = Color(0x1A388BFD),
    heat = listOf(Color(0xFF151B23), Color(0xFF033A16), Color(0xFF196C2E), Color(0xFF2EA043), Color(0xFF56D364)),
)

val LocalGh = staticCompositionLocalOf { LightGh }

/** GitHub Projects 单选选项颜色 → Primer 前景色（圆点、文字） */
fun GhColors.projectFg(c: ProjectColor): Color = when (c) {
    ProjectColor.Gray -> fgMuted
    ProjectColor.Blue -> accent
    ProjectColor.Green -> success
    ProjectColor.Yellow -> attention
    ProjectColor.Orange -> severe
    ProjectColor.Red -> danger
    ProjectColor.Pink -> sponsors
    ProjectColor.Purple -> done
}

/** GitHub Projects 单选选项颜色 → Primer 浅底色（标签底） */
fun GhColors.projectBg(c: ProjectColor): Color = when (c) {
    ProjectColor.Gray -> neutralMuted
    ProjectColor.Blue -> accentSubtle
    ProjectColor.Green -> successSubtle
    ProjectColor.Yellow -> attentionSubtle
    ProjectColor.Orange -> severeSubtle
    ProjectColor.Red -> dangerSubtle
    ProjectColor.Pink -> sponsorsSubtle
    ProjectColor.Purple -> doneSubtle
}

object Gh {
    val c: GhColors
        @Composable @ReadOnlyComposable get() = LocalGh.current
}

// Some vendor themes replace Android's monospace alias with the proportional UI face.
private val bundledMono = FontFamily(
    Font(R.font.jetbrains_mono_nl_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_nl_bold, FontWeight.Bold),
)

val Mono: FontFamily get() = AppFonts.current?.codeFont?.family ?: bundledMono

object Dimens {
    val pagePadding = 16.dp
    val cardPadding = 12.dp
    /** Primer borderRadius-medium：按钮、输入框、卡片统一 6dp */
    val cardRadius = 6.dp
    val radiusSmall = 6.dp
    val radius = 6.dp
    /** Primer borderRadius-large：菜单、弹窗、底部弹层 */
    val radiusOverlay = 12.dp
}

/** Primer 动效：短促、无回弹。进入减速，来回移动用对称曲线。 */
object Motion {
    const val FAST = 80
    const val NORMAL = 160
    const val SLOW = 240
    val Out = CubicBezierEasing(0.3f, 0.8f, 0.6f, 1f)
    val InOut = CubicBezierEasing(0.6f, 0f, 0.2f, 1f)
}

object TextSizes {
    val display = 24.sp
    val title = 20.sp
    val section = 16.sp
    val item = 15.sp
    val body = 14.sp
    val secondary = 13.sp
    val caption = 12.sp
    val tiny = 11.sp
}

@Composable
fun isDarkMode(): Boolean = when (Session.themeMode) {
    1 -> false
    2 -> true
    else -> isSystemInDarkTheme()
}

private val appTypography = Typography().run {
    copy(
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = TextSizes.title, lineHeight = 26.sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = TextSizes.section, lineHeight = 22.sp, letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = TextSizes.body, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(fontSize = TextSizes.item, lineHeight = 22.sp, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontSize = TextSizes.body, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(fontSize = TextSizes.caption, lineHeight = 16.sp, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontSize = TextSizes.body, lineHeight = 20.sp, letterSpacing = 0.sp),
        labelMedium = labelMedium.copy(fontSize = TextSizes.caption, lineHeight = 16.sp, letterSpacing = 0.sp),
    )
}

@Composable
fun MobileGhTheme(content: @Composable () -> Unit) {
    val dark = isDarkMode()
    val style = Session.accentStyle
    val palette = remember(dark, style) { withAccent(if (dark) DarkGh else LightGh, style) }
    val scheme = remember(palette) { palette.materialColors() }
    val custom = AppFonts.current?.interfaceFont?.family
    val typography = remember(custom) {
        if (custom == null) appTypography else with(appTypography) {
            copy(
                displayLarge = displayLarge.copy(fontFamily = custom),
                displayMedium = displayMedium.copy(fontFamily = custom),
                displaySmall = displaySmall.copy(fontFamily = custom),
                headlineLarge = headlineLarge.copy(fontFamily = custom),
                headlineMedium = headlineMedium.copy(fontFamily = custom),
                headlineSmall = headlineSmall.copy(fontFamily = custom),
                titleLarge = titleLarge.copy(fontFamily = custom),
                titleMedium = titleMedium.copy(fontFamily = custom),
                titleSmall = titleSmall.copy(fontFamily = custom),
                bodyLarge = bodyLarge.copy(fontFamily = custom),
                bodyMedium = bodyMedium.copy(fontFamily = custom),
                bodySmall = bodySmall.copy(fontFamily = custom),
                labelLarge = labelLarge.copy(fontFamily = custom),
                labelMedium = labelMedium.copy(fontFamily = custom),
                labelSmall = labelSmall.copy(fontFamily = custom),
            )
        }
    }
    CompositionLocalProvider(LocalGh provides palette) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

private fun GhColors.materialColors(): ColorScheme {
    val onAccent = if (dark) canvas else Color.White
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSubtle,
        onPrimaryContainer = accent,
        secondary = fgMuted,
        secondaryContainer = neutralMuted,
        onSecondaryContainer = fg,
        background = canvas,
        onBackground = fg,
        surface = canvas,
        onSurface = fg,
        surfaceVariant = canvasSubtle,
        onSurfaceVariant = fgMuted,
        surfaceContainer = canvasSubtle,
        surfaceContainerLow = canvas,
        surfaceContainerLowest = canvas,
        surfaceContainerHigh = canvasSubtle,
        surfaceContainerHighest = canvasSubtle,
        surfaceBright = canvasSubtle,
        outline = border,
        outlineVariant = borderMuted,
        // 下面这些不映射就会沿用 Material 默认的紫色 / 粉色：tertiary 与 errorContainer 会出现在
        // Chip、Radio、进度条、对话框等组件里，surfaceTint 会给有阴影的面板染上紫色。
        // Primer 的界面是扁平的，所以 surfaceTint 置为透明。
        tertiary = accent,
        onTertiary = onAccent,
        tertiaryContainer = accentSubtle,
        onTertiaryContainer = accent,
        error = danger,
        onError = onAccent,
        errorContainer = dangerSubtle,
        onErrorContainer = danger,
        surfaceTint = Color.Transparent,
        inverseSurface = fg,
        inverseOnSurface = canvas,
        inversePrimary = accentSubtle,
    )
}

internal fun withAccent(colors: GhColors, style: AccentStyle): GhColors {
    val accent = when (style) {
        AccentStyle.Default -> return colors
        AccentStyle.Slate -> if (colors.dark) Color(0xFF9FB7CE) else Color(0xFF425E7C)
        AccentStyle.Teal -> if (colors.dark) Color(0xFF88C5B9) else Color(0xFF28685E)
        AccentStyle.Violet -> if (colors.dark) Color(0xFFC1ADD9) else Color(0xFF67527F)
        AccentStyle.Rose -> if (colors.dark) Color(0xFFD0A8B5) else Color(0xFF815368)
    }
    return colors.copy(accent = accent, accentSubtle = accent.copy(alpha = if (colors.dark) 0.20f else 0.13f).compositeOver(colors.canvas))
}

private val bundledCodeStyle = TextStyle(fontFamily = bundledMono, fontSize = 12.5.sp, lineHeight = 19.sp)
val CodeStyle: TextStyle get() = AppFonts.current?.codeFont?.style ?: bundledCodeStyle

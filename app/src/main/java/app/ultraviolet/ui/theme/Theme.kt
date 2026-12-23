package app.ultraviolet.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ultraviolet.settings.AppFont
import app.ultraviolet.settings.AppearancePrefs
import app.ultraviolet.settings.ColourTheme
import app.ultraviolet.settings.ThemeMode
import java.util.Calendar

val Ultraviolet = Color(0xFF7C4DFF)
val LiveRed = Color(0xFFE91916)

/** Twitch's own purple: Bits, subs and shoutouts. */
val TwitchPurple = Color(0xFF9147FF)
/** [TwitchPurple] for text and small icons: lighter on a dark theme and darker on a light one, so they can be read. */
val twitchPurpleText: Color
    @Composable @ReadOnlyComposable get() =
        if (MaterialTheme.colorScheme.isDark) Color(0xFFBF94FF) else Color(0xFF772CE8)
/** The two sides of a prediction, as on twitch.tv. */
val PredictionBlue = Color(0xFF387AFF)
val PredictionPink = Color(0xFFF5009B)

/** Watch streaks and hype trains. */
val Flame = Color(0xFFFF7A3D)

/** The heart of support mode (ads left playing for a channel). */
val SupportPink = Color(0xFFFF6B9A)

/** Whether this is a dark theme, for colors that aren't the theme's own (names in chat, status bar icons). */
val ColorScheme.isDark: Boolean get() = background.luminance() < 0.5f

private val Dark = darkColorScheme(
    primary = Color(0xFFCBB8FF),
    onPrimary = Color(0xFF32008A),
    primaryContainer = Color(0xFF4B1EB8),
    onPrimaryContainer = Color(0xFFE7DEFF),
    secondary = Color(0xFFCAC3DC),
    secondaryContainer = Color(0xFF3A3450),
    onSecondaryContainer = Color(0xFFE8DEFF),
    tertiary = Color(0xFF7FD8C8),
)

private val Light = lightColorScheme(
    primary = Color(0xFF6236D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7DEFF),
    onPrimaryContainer = Color(0xFF1F0060),
    tertiary = Color(0xFF00695C),
)

/**
 * Dark mode on deep, near-black surfaces with a faint tint of the accent colour, stepping up evenly from the
 * background to the highest container: video and emotes stand out, and OLED screens stay mostly off.
 */
private fun ColorScheme.deepDark(): ColorScheme {
    val tint = primary
    fun tone(base: Long, amount: Float) = tint.copy(alpha = amount).compositeOver(Color(base))
    return copy(
        background = tone(0xFF09080C, 0.02f),
        surface = tone(0xFF09080C, 0.02f),
        surfaceDim = tone(0xFF09080C, 0.02f),
        surfaceContainerLowest = tone(0xFF050407, 0.02f),
        surfaceContainerLow = tone(0xFF100F14, 0.03f),
        surfaceContainer = tone(0xFF15141A, 0.04f),
        surfaceContainerHigh = tone(0xFF1C1B22, 0.05f),
        surfaceContainerHighest = tone(0xFF25232C, 0.06f),
        surfaceBright = tone(0xFF2C2A33, 0.06f),
        outlineVariant = tone(0xFF2E2C35, 0.05f),
    )
}

/** [deepDark] with true black behind everything (OLED pixels off); raised surfaces keep their steps above it. */
private fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
)

/** Rounder than Material's defaults: cards and sheets read as soft panels. */
private val UltravioletShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

/** Material's type scale with firmer titles and labels and slightly tighter headings. */
private val UltravioletType: Typography = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelMedium = t.labelMedium.copy(fontWeight = FontWeight.Medium),
    )
}

private fun fontFamilyOf(font: AppFont): FontFamily? = when (font) {
    AppFont.System -> null
    AppFont.SansSerif -> FontFamily.SansSerif
    AppFont.Serif -> FontFamily.Serif
    AppFont.Monospace -> FontFamily.Monospace
    AppFont.Cursive -> FontFamily.Cursive
}

/** Every style of the scale in [family] (null: as it is, Android's own typeface). */
private fun Typography.withFont(family: FontFamily?): Typography {
    if (family == null) return this
    fun TextStyle.f() = copy(fontFamily = family)
    return Typography(
        displayLarge = displayLarge.f(), displayMedium = displayMedium.f(), displaySmall = displaySmall.f(),
        headlineLarge = headlineLarge.f(), headlineMedium = headlineMedium.f(), headlineSmall = headlineSmall.f(),
        titleLarge = titleLarge.f(), titleMedium = titleMedium.f(), titleSmall = titleSmall.f(),
        bodyLarge = bodyLarge.f(), bodyMedium = bodyMedium.f(), bodySmall = bodySmall.f(),
        labelLarge = labelLarge.f(), labelMedium = labelMedium.f(), labelSmall = labelSmall.f(),
    )
}

/**
 * Light or dark, then the colours (Settings › Appearance): Material You on Android 12+ (Ultraviolet purple before
 * that), Ultraviolet purple, or one of Slimstream's colour themes ([PALETTES]; Seasonal picks the season's). With
 * "black background" on, dark mode uses near-black surfaces with a faint tint of the accent ([deepDark]).
 */
@Composable
fun UltravioletTheme(appearance: AppearancePrefs = AppearancePrefs(), content: @Composable () -> Unit) {
    val dark = when (appearance.mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val context = LocalContext.current
    val scheme = remember(appearance, dark) { colourScheme(appearance, dark, context) }
    val type = remember(appearance.font) { UltravioletType.withFont(fontFamilyOf(appearance.font)) }
    // Settings › Appearance › text and screen size: on top of the phone's own font and display size.
    val density = LocalDensity.current
    val scaled = remember(density, appearance.textScale, appearance.displayScale) {
        Density(density.density * appearance.displayScale / 100f, density.fontScale * appearance.textScale / 100f)
    }
    CompositionLocalProvider(LocalDensity provides scaled) {
        MaterialTheme(colorScheme = scheme, typography = type, shapes = UltravioletShapes, content = content)
    }
}

/** The theme [appearance] picks, Seasonal resolved to this month's season. */
fun resolvedColour(appearance: AppearancePrefs, month: Int = Calendar.getInstance().get(Calendar.MONTH) + 1): ColourTheme = when {
    appearance.colour == ColourTheme.Seasonal -> Seasons.of(month, Seasons.isSouth(appearance.hemisphere))
    appearance.colour == ColourTheme.Dynamic && Build.VERSION.SDK_INT < 31 -> ColourTheme.Ultraviolet
    else -> appearance.colour
}

private fun colourScheme(appearance: AppearancePrefs, dark: Boolean, context: Context): ColorScheme {
    val colour = resolvedColour(appearance)
    val palette = PALETTES[colour]
    val scheme = when {
        palette != null -> palette.scheme(dark)
        colour == ColourTheme.Dynamic && Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    // E-ink's dark mode is already pure black, without tints.
    return if (dark && appearance.blackDark && palette?.eink != true) scheme.deepDark().let { if (appearance.pureBlack) it.pureBlack() else it } else scheme
}

/** The swatch colour of [colour] in Settings (Dynamic: Material You's primary where there is one). */
fun swatchOf(colour: ColourTheme, dark: Boolean, context: Context, appearance: AppearancePrefs): Color = when (colour) {
    ColourTheme.Seasonal -> PALETTES.getValue(resolvedColour(appearance.copy(colour = ColourTheme.Seasonal))).let { if (dark) it.dark.accent else it.light.accent }
    ColourTheme.Dynamic -> if (Build.VERSION.SDK_INT >= 31) {
        (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary
    } else {
        if (dark) Dark.primary else Light.primary
    }
    ColourTheme.Ultraviolet -> if (dark) Dark.primary else Light.primary
    else -> PALETTES.getValue(colour).let { if (dark) it.dark.accent else it.light.accent }
}

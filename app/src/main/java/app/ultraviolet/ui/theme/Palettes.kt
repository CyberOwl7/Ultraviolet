package app.ultraviolet.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import app.ultraviolet.settings.ColourTheme
import app.ultraviolet.settings.Hemisphere
import java.util.TimeZone

/**
 * One mode of a colour theme: the accent, what goes on it, and the surfaces from the page background up to cards,
 * tracks (chips, inputs) and dividers. The values are Slimstream's (www/assets/css/themes.css there), each accent
 * checked there for 4.5:1 contrast against the card colour and against [onAccent].
 */
data class Tones(val accent: Color, val onAccent: Color, val bg: Color, val card: Color, val track: Color, val divider: Color)

data class Palette(val light: Tones, val dark: Tones, val eink: Boolean = false)

private fun c(hex: Long) = Color(0xFF000000 or hex)

private fun tones(accent: Long, on: Long, bg: Long, card: Long, track: Long, divider: Long) =
    Tones(c(accent), c(on), c(bg), c(card), c(track), c(divider))

/** Slimstream's default surfaces, for its themes that don't tint their own (Forest). */
private const val BG = 0xF2F4F3L
private const val CARD = 0xFFFFFFL
private const val TRACK = 0xE9EEECL
private const val DIVIDER = 0xE4E9E7L
private const val D_BG = 0x101614L
private const val D_CARD = 0x1B2220L
private const val D_TRACK = 0x29312EL

/** The colour themes taken from Slimstream (all but Dynamic, Ultraviolet and Seasonal, which is resolved first). */
val PALETTES: Map<ColourTheme, Palette> = mapOf(
    ColourTheme.Forest to Palette(
        tones(0x2E7D5B, 0xFFFFFF, BG, CARD, TRACK, DIVIDER),
        tones(0x7FD4A8, 0x192720, D_BG, D_CARD, D_TRACK, D_TRACK),
    ),
    ColourTheme.Winter to Palette(
        tones(0x2B6A9E, 0xFFFFFF, 0xEAEEF1, 0xFCFDFE, 0xE2E8EB, 0xDEE4E7),
        tones(0xA3CDF3, 0x1D2629, 0x171B1E, 0x1F2427, 0x2A3033, 0x2A3033),
    ),
    ColourTheme.Spring to Palette(
        tones(0xA83B6D, 0xFFFFFF, 0xF1ECEF, 0xFEFCFD, 0xEAE5E8, 0xE6E2E4),
        tones(0xF5A6C9, 0x272124, 0x1C191B, 0x242224, 0x302D30, 0x302D30),
    ),
    ColourTheme.Summer to Palette(
        tones(0xB03C20, 0xFFFFFF, 0xF2ECEA, 0xFEFCFC, 0xEAE5E4, 0xE6E2DF),
        tones(0xFFA088, 0x28201D, 0x1C1917, 0x252220, 0x302D2B, 0x302D2B),
    ),
    ColourTheme.Autumn to Palette(
        tones(0x9A4A1A, 0xFFFFFF, 0xF0ECEA, 0xFEFDFC, 0xE9E6E3, 0xE5E3DF),
        tones(0xEDA872, 0x26211A, 0x1B1916, 0x24221E, 0x2F2E2A, 0x2F2E2A),
    ),
    ColourTheme.Ocean to Palette(
        tones(0x00738A, 0xFFFFFF, 0xEDF1F2, 0xFFFFFF, 0xE4EAEB, 0xDFE6E6),
        tones(0x72D2E2, 0x172627, 0x121818, 0x1B2223, 0x272F30, 0x272F30),
    ),
    ColourTheme.Lavender to Palette(
        tones(0x6552C4, 0xFFFFFF, 0xEDEDF3, 0xFDFDFE, 0xE6E7EE, 0xE1E3E9),
        tones(0xBAB0FA, 0x20222A, 0x181A1E, 0x202328, 0x2B2E34, 0x2B2E34),
    ),
    ColourTheme.Berry to Palette(
        tones(0x9B2457, 0xFFFFFF, 0xF2EFF0, 0xFFFFFF, 0xE9E7E9, 0xE4E3E4),
        tones(0xF191B9, 0x271F23, 0x161617, 0x202021, 0x2C2C2E, 0x2C2C2E),
    ),
    ColourTheme.Midnight to Palette(
        tones(0x34449C, 0xFFFFFF, 0xE7E9F0, 0xFBFBFD, 0xE0E4EB, 0xDDE1E7),
        tones(0xA1ACF6, 0x1D222A, 0x191C23, 0x20242B, 0x2A2E36, 0x2A2E36),
    ),
    ColourTheme.Red to Palette(
        tones(0xBF2A3C, 0xFFFFFF, 0xF3EFF0, 0xFFFFFF, 0xEAE8E8, 0xE5E3E3),
        tones(0xF6908F, 0x271E1D, 0x161616, 0x201F1F, 0x2D2C2C, 0x2D2C2C),
    ),
    ColourTheme.Orange to Palette(
        tones(0xA84C00, 0xFFFFFF, 0xF2F0EE, 0xFFFFFF, 0xE9E9E6, 0xE4E5E1),
        tones(0xF7A660, 0x272118, 0x161614, 0x20201E, 0x2D2D2A, 0x2D2D2A),
    ),
    ColourTheme.Yellow to Palette(
        tones(0x806100, 0xFFFFFF, 0xF1F1EE, 0xFFFFFF, 0xE8E9E6, 0xE3E5E1),
        tones(0xF2CF5B, 0x272617, 0x161814, 0x20221D, 0x2C2F2A, 0x2C2F2A),
    ),
    ColourTheme.Green to Palette(
        tones(0x287836, 0xFFFFFF, 0xEEF1EF, 0xFFFFFF, 0xE5EAE8, 0xE0E6E3),
        tones(0x88D391, 0x1A271E, 0x131816, 0x1C2220, 0x282F2C, 0x282F2C),
    ),
    ColourTheme.Blue to Palette(
        tones(0x2A63C4, 0xFFFFFF, 0xEEF1F4, 0xFFFFFF, 0xE5EAED, 0xE0E5E8),
        tones(0x93B8F7, 0x1B232A, 0x131719, 0x1C2123, 0x282E31, 0x282E31),
    ),
    ColourTheme.Purple to Palette(
        tones(0x7246BD, 0xFFFFFF, 0xF0F0F3, 0xFFFFFF, 0xE8E8ED, 0xE3E4E8),
        tones(0xC6A8F5, 0x21212A, 0x151619, 0x1E2023, 0x2A2D31, 0x2A2D31),
    ),
    ColourTheme.Pink to Palette(
        tones(0xB5316F, 0xFFFFFF, 0xF2EFF1, 0xFFFFFF, 0xEAE8EA, 0xE5E4E5),
        tones(0xF79CC4, 0x272024, 0x161617, 0x202022, 0x2D2D2F, 0x2D2D2F),
    ),
    ColourTheme.Camino to Palette(
        tones(0xB51D9B, 0xFFFFFF, 0xF2EFF2, 0xFFFFFF, 0xEAE7EC, 0xE5E3E6),
        tones(0xFF8FE8, 0x281E28, 0x171619, 0x201F23, 0x2D2C30, 0x2D2C30),
    ),
    // Slimstream gives Gray its default (faintly green) surfaces; neutral ones here, so it is really gray.
    ColourTheme.Gray to Palette(
        tones(0x53606A, 0xFFFFFF, 0xF2F3F4, 0xFFFFFF, 0xE9EBEC, 0xE4E6E7),
        tones(0xB6C0C6, 0x202424, 0x141516, 0x1E1F21, 0x2B2D2F, 0x2B2D2F),
    ),
    // Maximum contrast, no tints.
    ColourTheme.EInk to Palette(
        tones(0x1D1D1D, 0xFFFFFF, 0xFFFFFF, 0xFFFFFF, 0xE6E6E6, 0xBDBDBD),
        tones(0xF2F2F2, 0x000000, 0x000000, 0x000000, 0x262626, 0x4D4D4D),
        eink = true,
    ),
)

/** Slimstream's seasons: meteorological (Dec-Feb winter in the north), swapped in the southern hemisphere. */
object Seasons {
    /** [month] 1-12. */
    fun of(month: Int, south: Boolean): ColourTheme {
        val north = ((month % 12) / 3) // 0 winter (Dec-Feb), 1 spring, 2 summer, 3 autumn
        return ColourTheme.SEASONS[if (south) (north + 2) % 4 else north]
    }

    fun isSouth(h: Hemisphere, zone: TimeZone = TimeZone.getDefault()): Boolean = when (h) {
        Hemisphere.North -> false
        Hemisphere.South -> true
        Hemisphere.Auto -> guessSouth(zone)
    }

    /** Daylight saving in January means south; without it, by the zone's name (Slimstream's list). */
    fun guessSouth(zone: TimeZone, year: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): Boolean {
        val jan = java.util.GregorianCalendar(zone).apply { clear(); set(year, 0, 1) }.timeInMillis
        val jul = java.util.GregorianCalendar(zone).apply { clear(); set(year, 6, 1) }.timeInMillis
        val janOffset = zone.getOffset(jan)
        val julOffset = zone.getOffset(jul)
        if (janOffset != julOffset) return janOffset > julOffset
        return SOUTH_ZONES.any { zone.id.startsWith(it) }
    }

    private val SOUTH_ZONES = listOf(
        "Australia/", "Antarctica/", "America/Argentina", "America/Buenos_Aires", "America/Sao_Paulo", "America/Santiago",
        "America/Montevideo", "America/Asuncion", "America/La_Paz", "America/Lima", "America/Punta_Arenas",
        "Africa/Johannesburg", "Africa/Maputo", "Africa/Harare", "Africa/Windhoek", "Africa/Lusaka", "Africa/Gaborone",
        "Africa/Maseru", "Africa/Mbabane", "Africa/Blantyre", "Indian/Mauritius", "Indian/Reunion", "Indian/Antananarivo",
        "Pacific/Auckland", "Pacific/Chatham", "Pacific/Fiji", "Pacific/Tongatapu", "Pacific/Apia", "Pacific/Noumea",
        "Pacific/Port_Moresby", "Pacific/Efate", "Pacific/Tahiti", "Pacific/Easter", "Atlantic/Stanley",
    )
}

/** The same lightness and saturation, the hue turned by [degrees]: a companion colour for `tertiary`. */
private fun Color.turned(degrees: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees + 360f) % 360f
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun contrast(a: Color, b: Color): Float {
    val x = a.luminance()
    val y = b.luminance()
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

/** [this], darkened (light mode) or lightened (dark mode) just enough for 4.5:1 against each of [against]. */
private fun Color.readableOn(dark: Boolean, against: List<Color>): Color {
    val toward = if (dark) Color.White else Color.Black
    var step = 0f
    var c = this
    while (step < 1f && against.any { contrast(c, it) < 4.5f }) {
        step += 0.05f
        c = lerp(this, toward, step)
    }
    return c
}

/**
 * A full Material colour scheme from one mode of a palette: accent roles from the accent, containers stepping from
 * the page background through cards to tracks, neutral text. Secondary is the accent toned down towards the text
 * colour, tertiary the accent's hue turned 60°.
 */
fun Palette.scheme(dark: Boolean): ColorScheme {
    val t = if (dark) this.dark else light
    val onSurface = when {
        eink -> if (dark) Color.White else Color.Black
        dark -> Color(0xFFE3E3E4)
        else -> Color(0xFF1B1C1D)
    }
    val onSurfaceVariant = when {
        eink -> if (dark) Color(0xFFD9D9D9) else Color(0xFF262626)
        dark -> Color(0xFFC4C6C9)
        else -> Color(0xFF44474A)
    }
    val outline = if (eink) t.divider else if (dark) Color(0xFF8E9194) else Color(0xFF74777A)
    val primaryContainer = when {
        eink -> t.track
        dark -> lerp(t.card, t.accent, 0.30f)
        else -> lerp(t.card, t.accent, 0.16f)
    }
    val onPrimaryContainer = when {
        eink -> onSurface
        dark -> lerp(t.accent, Color.White, 0.6f)
        else -> lerp(t.accent, Color.Black, 0.45f)
    }
    val secondary = if (eink) t.accent else lerp(t.accent, onSurfaceVariant, 0.45f).readableOn(dark, listOf(t.bg, t.card, t.onAccent))
    val secondaryContainer = if (eink) t.track else lerp(t.track, t.accent, if (dark) 0.20f else 0.12f)
    // The turned hue can be much brighter (yellow, green): pulled back to 4.5:1 on the page, cards and onTertiary.
    val tertiary = if (eink) t.accent else t.accent.turned(60f).readableOn(dark, listOf(t.bg, t.card, t.onAccent))
    val tertiaryContainer = if (eink) t.track else lerp(t.card, tertiary, if (dark) 0.30f else 0.16f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = t.accent,
        onPrimary = t.onAccent,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = lerp(t.accent, if (dark) Color.Black else Color.White, 0.5f),
        secondary = secondary,
        onSecondary = t.onAccent,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSurface,
        tertiary = tertiary,
        onTertiary = t.onAccent,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onSurface,
        background = t.bg,
        onBackground = onSurface,
        surface = t.bg,
        onSurface = onSurface,
        surfaceVariant = t.track,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = t.accent,
        inverseSurface = onSurface,
        inverseOnSurface = t.bg,
        outline = outline,
        outlineVariant = t.divider,
        surfaceDim = if (dark) t.bg else lerp(t.bg, Color.Black, 0.04f),
        surfaceBright = if (dark) lerp(t.track, Color.White, 0.04f) else t.card,
        surfaceContainerLowest = if (dark) lerp(t.bg, Color.Black, 0.3f) else t.card,
        surfaceContainerLow = if (dark) lerp(t.bg, t.card, 0.5f) else t.card,
        surfaceContainer = if (dark) t.card else lerp(t.card, t.track, 0.35f),
        surfaceContainerHigh = if (dark) lerp(t.card, t.track, 0.5f) else lerp(t.card, t.track, 0.7f),
        surfaceContainerHighest = t.track,
    )
}

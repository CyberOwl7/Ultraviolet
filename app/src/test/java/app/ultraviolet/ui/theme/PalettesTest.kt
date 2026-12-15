package app.ultraviolet.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.ultraviolet.settings.AppearancePrefs
import app.ultraviolet.settings.ColourTheme
import app.ultraviolet.settings.Hemisphere
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class PalettesTest {
    @Test
    fun everySlimstreamThemeHasAPalette() {
        val needed = ColourTheme.entries - listOf(ColourTheme.Dynamic, ColourTheme.Ultraviolet, ColourTheme.Seasonal)
        assertEquals(needed.toSet(), PALETTES.keys)
    }

    @Test
    fun seasonsAreMeteorologicalAndSwapSouth() {
        assertEquals(ColourTheme.Winter, Seasons.of(12, south = false))
        assertEquals(ColourTheme.Winter, Seasons.of(2, south = false))
        assertEquals(ColourTheme.Spring, Seasons.of(3, south = false))
        assertEquals(ColourTheme.Autumn, Seasons.of(11, south = false))
        assertEquals(ColourTheme.Summer, Seasons.of(1, south = true))
        assertEquals(ColourTheme.Winter, Seasons.of(7, south = true))
    }

    @Test
    fun hemisphereGuessedFromDaylightSavingOrZoneName() {
        assertTrue(Seasons.guessSouth(TimeZone.getTimeZone("Australia/Sydney"), 2026)) // DST in January
        assertTrue(Seasons.guessSouth(TimeZone.getTimeZone("America/Sao_Paulo"), 2026)) // no DST, by name
        assertFalse(Seasons.guessSouth(TimeZone.getTimeZone("Europe/Amsterdam"), 2026))
        assertFalse(Seasons.guessSouth(TimeZone.getTimeZone("Asia/Tokyo"), 2026))
        assertTrue(Seasons.isSouth(Hemisphere.South, TimeZone.getTimeZone("Europe/Amsterdam")))
    }

    @Test
    fun seasonalResolvesToThisMonthsSeason() {
        val p = AppearancePrefs(colour = ColourTheme.Seasonal, hemisphere = Hemisphere.North)
        assertEquals(ColourTheme.Autumn, resolvedColour(p, month = 11))
        assertEquals(ColourTheme.Ocean, resolvedColour(p.copy(colour = ColourTheme.Ocean), month = 11))
    }

    @Test
    fun schemesKeepTextReadableAndModesApart() {
        PALETTES.forEach { (name, palette) ->
            val light = palette.scheme(dark = false)
            val dark = palette.scheme(dark = true)
            assertTrue("$name light background", light.background.luminance() > 0.5f)
            assertTrue("$name dark background", dark.background.luminance() < 0.1f)
            // Slimstream checked accents for 4.5:1 on cards; text must stay readable on every container too.
            listOf(light, dark).forEach { s ->
                listOf(s.background, s.surfaceContainer, s.surfaceContainerHighest).forEach { bg ->
                    assertTrue("$name text on $bg", contrast(s.onSurface, bg) >= 7f)
                }
                assertTrue("$name on primary", contrast(s.onPrimary, s.primary) >= 4.5f)
                assertTrue("$name on primary container", contrast(s.onPrimaryContainer, s.primaryContainer) >= 4.5f)
                // Secondary and tertiary are used as text colours on the page too (e.g. redemption headers).
                listOf(s.secondary to s.onSecondary, s.tertiary to s.onTertiary).forEach { (c, on) ->
                    assertTrue("$name $c on background", contrast(c, s.background) >= 4.5f)
                    assertTrue("$name $c on cards", contrast(c, s.surfaceContainerLowest) >= 4.5f)
                    assertTrue("$name on $c", contrast(on, c) >= 4.5f)
                }
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }
}

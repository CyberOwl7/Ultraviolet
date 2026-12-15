package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.appearanceSettings by preferencesDataStore("appearance")

/** Light or dark: as the system says, or always one of them. */
enum class ThemeMode { System, Light, Dark }

/**
 * The app's colours. [Dynamic] is Material You (Android 12+; Ultraviolet before that), [Ultraviolet] the app's own
 * purple; the rest are Slimstream's colour themes, [Seasonal] following the season (see ui/theme/Seasons).
 */
enum class ColourTheme {
    Dynamic, Ultraviolet,
    Seasonal, Winter, Spring, Summer, Autumn,
    Forest, Ocean, Lavender, Berry, Midnight, Red, Orange, Yellow, Green, Blue, Purple, Pink, Camino, Gray, EInk,
    ;

    companion object {
        val SEASONS = listOf(Winter, Spring, Summer, Autumn)
        val COLOURS = listOf(Forest, Ocean, Lavender, Berry, Midnight, Red, Orange, Yellow, Green, Blue, Purple, Pink, Camino, Gray, EInk)
    }
}

/** Where the seasons are counted from, for [ColourTheme.Seasonal]: [Auto] guesses from the time zone. */
enum class Hemisphere { Auto, North, South }

/** The app's typeface: Android's own, or one of its generic families. */
enum class AppFont { System, SansSerif, Serif, Monospace, Cursive }

/** Text and screen (display) size steps, in percent of Android's own (which stays as set in the phone's settings). */
object UiScales {
    val TEXT = listOf(80, 90, 100, 110, 120, 135, 150, 175, 200)
    val DISPLAY = listOf(70, 80, 90, 100, 110, 120, 135, 150)

    /** A stored percentage, kept in a sane range (a broken value can't make the app unusable). */
    fun clamp(percent: Int?, range: IntRange): Int = (percent ?: 100).coerceIn(range)
}

data class AppearancePrefs(
    val mode: ThemeMode = ThemeMode.System,
    val colour: ColourTheme = ColourTheme.Dynamic,
    /** Dark mode on near-black surfaces (video and emotes stand out, OLED screens stay mostly off). */
    val blackDark: Boolean = true,
    /** With [blackDark]: true black (#000) behind everything, for OLED screens, instead of the tinted near-black. */
    val pureBlack: Boolean = false,
    val hemisphere: Hemisphere = Hemisphere.Auto,
    val font: AppFont = AppFont.System,
    /** Text size in the app, on top of the phone's font size (percent). */
    val textScale: Int = 100,
    /** Screen size in the app: everything bigger or smaller, on top of the phone's display size (percent). */
    val displayScale: Int = 100,
)

/** Settings › Appearance. A setting, not account data: logging out keeps it. */
@Singleton
class AppearanceSettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val modeKey = stringPreferencesKey("mode")
    private val colourKey = stringPreferencesKey("colour")
    private val blackDarkKey = booleanPreferencesKey("black_dark")
    private val pureBlackKey = booleanPreferencesKey("pure_black")
    private val hemisphereKey = stringPreferencesKey("hemisphere")
    private val fontKey = stringPreferencesKey("font")
    private val textScaleKey = intPreferencesKey("text_scale")
    private val displayScaleKey = intPreferencesKey("display_scale")

    val prefs: Flow<AppearancePrefs> = context.appearanceSettings.data.map { p ->
        val d = AppearancePrefs()
        AppearancePrefs(
            mode = p[modeKey].toEnum(d.mode),
            colour = p[colourKey].toEnum(d.colour),
            blackDark = p[blackDarkKey] ?: d.blackDark,
            pureBlack = p[pureBlackKey] ?: d.pureBlack,
            hemisphere = p[hemisphereKey].toEnum(d.hemisphere),
            font = p[fontKey].toEnum(d.font),
            textScale = UiScales.clamp(p[textScaleKey], 50..250),
            displayScale = UiScales.clamp(p[displayScaleKey], 50..200),
        )
    }.distinctUntilChanged()

    suspend fun setMode(mode: ThemeMode) = context.appearanceSettings.edit { it[modeKey] = mode.name }
    suspend fun setColour(colour: ColourTheme) = context.appearanceSettings.edit { it[colourKey] = colour.name }
    suspend fun setBlackDark(on: Boolean) = context.appearanceSettings.edit { it[blackDarkKey] = on }
    suspend fun setPureBlack(on: Boolean) = context.appearanceSettings.edit { it[pureBlackKey] = on }
    suspend fun setHemisphere(h: Hemisphere) = context.appearanceSettings.edit { it[hemisphereKey] = h.name }
    suspend fun setFont(f: AppFont) = context.appearanceSettings.edit { it[fontKey] = f.name }
    suspend fun setTextScale(percent: Int) = context.appearanceSettings.edit { it[textScaleKey] = percent }
    suspend fun setDisplayScale(percent: Int) = context.appearanceSettings.edit { it[displayScaleKey] = percent }
}

private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E = enumValues<E>().firstOrNull { it.name == this } ?: default

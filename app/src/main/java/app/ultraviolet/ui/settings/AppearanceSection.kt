package app.ultraviolet.ui.settings

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.AppFont
import app.ultraviolet.settings.AppearancePrefs
import app.ultraviolet.settings.AppearanceSettings
import app.ultraviolet.settings.ColourTheme
import app.ultraviolet.settings.Hemisphere
import app.ultraviolet.settings.ThemeMode
import app.ultraviolet.settings.UiScales
import app.ultraviolet.ui.common.ChipChoices
import app.ultraviolet.ui.theme.isDark
import app.ultraviolet.ui.theme.swatchOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AppearanceViewModel @Inject constructor(private val settings: AppearanceSettings) : ViewModel(screenScope()) {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, AppearancePrefs())

    fun setMode(m: ThemeMode) = viewModelScope.launch { settings.setMode(m) }
    fun setColour(c: ColourTheme) = viewModelScope.launch { settings.setColour(c) }
    fun setBlackDark(on: Boolean) = viewModelScope.launch { settings.setBlackDark(on) }
    fun setPureBlack(on: Boolean) = viewModelScope.launch { settings.setPureBlack(on) }
    fun setHemisphere(h: Hemisphere) = viewModelScope.launch { settings.setHemisphere(h) }
    fun setFont(f: AppFont) = viewModelScope.launch { settings.setFont(f) }
    fun setTextScale(percent: Int) = viewModelScope.launch { settings.setTextScale(percent) }
    fun setDisplayScale(percent: Int) = viewModelScope.launch { settings.setDisplayScale(percent) }
}

internal fun LazyListScope.appearanceSettings() {
    item { AppearanceSection() }
}

/** Settings › Appearance: light/dark, black dark mode, the colour theme (Slimstream's set) and, for Seasonal, the hemisphere. */
@Composable
private fun AppearanceSection(vm: AppearanceViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Column {
        Heading(stringResource(R.string.settings_heading_theme))
        Label(stringResource(R.string.appearance_mode))
        ChipChoices(ThemeMode.entries, prefs.mode, vm::setMode) {
            stringResource(
                when (it) {
                    ThemeMode.System -> R.string.appearance_mode_system
                    ThemeMode.Light -> R.string.appearance_mode_light
                    ThemeMode.Dark -> R.string.appearance_mode_dark
                },
            )
        }
        SwitchRow(stringResource(R.string.appearance_black), stringResource(R.string.appearance_black_summary), prefs.blackDark, vm::setBlackDark)
        if (prefs.blackDark) {
            SwitchRow(stringResource(R.string.appearance_pure_black), stringResource(R.string.appearance_pure_black_summary), prefs.pureBlack, vm::setPureBlack)
        }

        Label(stringResource(R.string.appearance_colour))
        val own = if (Build.VERSION.SDK_INT >= 31) listOf(ColourTheme.Dynamic, ColourTheme.Ultraviolet) else listOf(ColourTheme.Ultraviolet)
        val picked = if (prefs.colour == ColourTheme.Dynamic && Build.VERSION.SDK_INT < 31) ColourTheme.Ultraviolet else prefs.colour
        SwatchGroup(stringResource(R.string.appearance_group_app), own, picked, prefs, vm::setColour)
        SwatchGroup(stringResource(R.string.appearance_group_seasons), listOf(ColourTheme.Seasonal) + ColourTheme.SEASONS, picked, prefs, vm::setColour)
        SwatchGroup(stringResource(R.string.appearance_group_colours), ColourTheme.COLOURS, picked, prefs, vm::setColour)

        if (prefs.colour == ColourTheme.Seasonal) {
            Label(stringResource(R.string.appearance_hemisphere))
            ChipChoices(Hemisphere.entries, prefs.hemisphere, vm::setHemisphere) {
                stringResource(
                    when (it) {
                        Hemisphere.Auto -> R.string.appearance_hemisphere_auto
                        Hemisphere.North -> R.string.appearance_hemisphere_north
                        Hemisphere.South -> R.string.appearance_hemisphere_south
                    },
                )
            }
        }

        Heading(stringResource(R.string.settings_heading_text))
        ChoiceRow(
            R.string.appearance_font, prefs.font, AppFont.entries,
            label = {
                when (it) {
                    AppFont.System -> R.string.appearance_font_system
                    AppFont.SansSerif -> R.string.appearance_font_sans
                    AppFont.Serif -> R.string.appearance_font_serif
                    AppFont.Monospace -> R.string.appearance_font_mono
                    AppFont.Cursive -> R.string.appearance_font_cursive
                }
            },
            onChoose = vm::setFont,
        )
        PercentRow(R.string.appearance_text_size, prefs.textScale, UiScales.TEXT, vm::setTextScale)
        PercentRow(R.string.appearance_display_size, prefs.displayScale, UiScales.DISPLAY, vm::setDisplayScale)
        Hint(stringResource(R.string.appearance_size_summary))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwatchGroup(title: String, colours: List<ColourTheme>, picked: ColourTheme, prefs: AppearancePrefs, onPick: (ColourTheme) -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp).searchTarget(title),
    )
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        // As many as fit, sharing the row's whole width (less a rounding pixel, so the last one stays on it).
        val gap = 4.dp
        val columns = ((maxWidth + gap) / (SWATCH_MIN_WIDTH + gap)).toInt().coerceAtLeast(1)
        val width = (maxWidth - gap * (columns - 1)) / columns - 0.5.dp
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            colours.forEach { c -> Swatch(c, c == picked, prefs, Modifier.width(width)) { onPick(c) } }
        }
    }
}

/** A circle in the theme's accent (for this light/dark), its name below; the picked one ringed and ticked. */
@Composable
private fun Swatch(colour: ColourTheme, selected: Boolean, prefs: AppearancePrefs, modifier: Modifier, onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.isDark
    val fill = swatchOf(colour, dark, LocalContext.current, prefs)
    val mark = if (fill.luminance() > 0.5f) Color.Black else Color.White
    Column(
        modifier.clip(MaterialTheme.shapes.small)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(40.dp)
                .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .padding(4.dp)
                .clip(CircleShape)
                .background(fill),
            contentAlignment = Alignment.Center,
        ) {
            when {
                selected -> Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = mark)
                colour == ColourTheme.Dynamic || colour == ColourTheme.Seasonal -> Icon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp), tint = mark)
            }
        }
        Text(
            stringResource(colour.label),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private val SWATCH_MIN_WIDTH = 68.dp

private val ColourTheme.label: Int
    get() = when (this) {
        ColourTheme.Dynamic -> R.string.colour_dynamic
        ColourTheme.Ultraviolet -> R.string.colour_ultraviolet
        ColourTheme.Seasonal -> R.string.colour_seasonal
        ColourTheme.Winter -> R.string.colour_winter
        ColourTheme.Spring -> R.string.colour_spring
        ColourTheme.Summer -> R.string.colour_summer
        ColourTheme.Autumn -> R.string.colour_autumn
        ColourTheme.Forest -> R.string.colour_forest
        ColourTheme.Ocean -> R.string.colour_ocean
        ColourTheme.Lavender -> R.string.colour_lavender
        ColourTheme.Berry -> R.string.colour_berry
        ColourTheme.Midnight -> R.string.colour_midnight
        ColourTheme.Red -> R.string.colour_red
        ColourTheme.Orange -> R.string.colour_orange
        ColourTheme.Yellow -> R.string.colour_yellow
        ColourTheme.Green -> R.string.colour_green
        ColourTheme.Blue -> R.string.colour_blue
        ColourTheme.Purple -> R.string.colour_purple
        ColourTheme.Pink -> R.string.colour_pink
        ColourTheme.Camino -> R.string.colour_camino
        ColourTheme.Gray -> R.string.colour_gray
        ColourTheme.EInk -> R.string.colour_eink
    }

/** A size in percent of the phone's own ("Default" at 100); tap for the list. */
@Composable
private fun PercentRow(@StringRes title: Int, current: Int, options: List<Int>, onChoose: (Int) -> Unit) =
    ChoiceMenuRow(title, current, options.including(current), {
        if (it == 100) stringResource(R.string.appearance_size_default) else stringResource(R.string.appearance_size_percent, it)
    }, onChoose)

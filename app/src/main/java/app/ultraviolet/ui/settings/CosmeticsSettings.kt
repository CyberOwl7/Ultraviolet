package app.ultraviolet.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.emotes.EmoteProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Whether 7TV is switched on in Settings › Emotes. */
internal fun sevenTvOn(settings: SettingsStore): Flow<Boolean> = settings.emoteProviders.map { EmoteProvider.SevenTv in it }.distinctUntilChanged()

/** Settings › Chat: "7TV name paints" (on by default; shown off while 7TV itself is off, and then does nothing). */
@Composable
internal fun StvPaintsSwitch(prefs: ChatDisplayPrefs, vm: ChatDisplayViewModel) {
    val sevenTv by vm.sevenTv.collectAsStateWithLifecycle()
    SwitchRow(
        stringResource(R.string.settings_stv_paints),
        stringResource(if (sevenTv) R.string.settings_stv_paints_summary else R.string.settings_stv_paints_needs_7tv),
        prefs.stvPaints && sevenTv,
    ) { on -> if (sevenTv) vm.setStvPaints(on) }
}

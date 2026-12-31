package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.settings.AwayAction
import app.ultraviolet.settings.NotificationArtwork
import app.ultraviolet.settings.PlayerBackAction

/**
 * Settings › Picture-in-picture & background: the mini player, back on the player, leaving the app (with or without a PiP window),
 * lurking on the way out, and what the stream does while the app is out of sight (AwayBehaviour, MainActivity).
 */
internal fun LazyListScope.pipSettings(miniPlayer: Boolean, setMiniPlayer: (Boolean) -> Unit) {
    item { PipSettingsSection(miniPlayer, setMiniPlayer) }
}

@Composable
private fun PipSettingsSection(miniPlayer: Boolean, setMiniPlayer: (Boolean) -> Unit, vm: PlayerSettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Column {
        Heading(stringResource(R.string.settings_pip_back))
        SwitchRow(stringResource(R.string.mini_player), stringResource(R.string.mini_player_summary), miniPlayer, setMiniPlayer)
        // With the mini player off, back closes the stream where it would have gone there: the choice says so.
        ChoiceRow(
            R.string.player_back,
            if (prefs.playerBack == PlayerBackAction.MiniPlayer && !miniPlayer) PlayerBackAction.Close else prefs.playerBack,
            PlayerBackAction.entries.filter { miniPlayer || it != PlayerBackAction.MiniPlayer },
            ::playerBackLabel, vm::setPlayerBack, R.string.player_back_summary,
        )
        SwitchRow(stringResource(R.string.back_to_pip), stringResource(R.string.back_to_pip_summary), prefs.backToPip, vm::setBackToPip)

        Heading(stringResource(R.string.settings_pip_leaving))
        SwitchRow(stringResource(R.string.pip_leaving_player), stringResource(R.string.pip_leaving_player_summary), prefs.pipLeavingPlayer, vm::setPipLeavingPlayer)
        SwitchRow(stringResource(R.string.pip_leaving_mini), stringResource(R.string.pip_leaving_mini_summary), prefs.pipLeavingMini, vm::setPipLeavingMini)
        SwitchRow(stringResource(R.string.pip_while_lurking), stringResource(R.string.pip_while_lurking_summary), prefs.pipWhileLurking, vm::setPipWhileLurking)
        SwitchRow(stringResource(R.string.lurk_in_pip), stringResource(R.string.lurk_in_pip_summary), prefs.lurkInPip, vm::setLurkInPip)
        ChoiceRow(R.string.pip_closed, prefs.pipClosed, AwayAction.entries, ::awayLabel, vm::setPipClosed)

        Heading(stringResource(R.string.settings_pip_away))
        ChoiceRow(R.string.away_action, prefs.away, AwayAction.entries, ::awayLabel, vm::setAway, R.string.away_action_summary)
        ChoiceRow(R.string.screen_off_action, prefs.screenOff, listOf<AwayAction?>(null) + AwayAction.entries, { a -> a?.let(::awayLabel) ?: R.string.away_same }, vm::setScreenOff)
        ChoiceRow(
            R.string.notification_artwork, prefs.notificationArtwork, NotificationArtwork.entries, ::artworkLabel, vm::setNotificationArtwork,
            R.string.notification_artwork_summary,
        )
        SwitchRow(stringResource(R.string.end_auto_lurk), stringResource(R.string.end_auto_lurk_summary), prefs.endAutoLurk, vm::setEndAutoLurk)
    }
}

@StringRes
private fun playerBackLabel(a: PlayerBackAction): Int = when (a) {
    PlayerBackAction.MiniPlayer -> R.string.player_back_mini
    PlayerBackAction.Pip -> R.string.player_back_pip
    PlayerBackAction.Background -> R.string.player_back_background
    PlayerBackAction.Close -> R.string.player_back_close
}

@StringRes
internal fun awayLabel(a: AwayAction): Int = when (a) {
    AwayAction.KeepPlaying -> R.string.away_keep
    AwayAction.Lurk -> R.string.away_lurk
    AwayAction.LurkWithSound -> R.string.away_lurk_sound
    AwayAction.Pause -> R.string.away_pause
    AwayAction.Stop -> R.string.away_stop
}

package app.ultraviolet.ui.home

import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.BackgroundLurk
import app.ultraviolet.streaks.StreakWorker
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.settings.LurkSetup
import app.ultraviolet.ui.settings.rememberLurkSetup
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The home screen menu's Auto-lurk entry: starts the background lurk right away, without opening a channel (it
 * turns the setting on and runs the watch streak check now, which lurks the picked channels, streaks first, up to two
 * at once), or, while it lurks, stops it (the setting goes off, so the next check doesn't start it again).
 */
@HiltViewModel
class AutoLurkMenuViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val autoLurk: AutoLurk,
    private val streaks: WatchStreaks,
    private val lurk: BackgroundLurk,
) : ViewModel() {
    /** Something is being lurked now: the entry offers Stop (otherwise Start, which also checks at once when it's on). */
    val engaged = lurk.sessions.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Turns auto-lurk on and checks now; [done] gets the message to show. */
    fun start(done: (Int) -> Unit) = viewModelScope.launch {
        val p = streaks.prefs.first()
        if (p.allChannels.isEmpty()) {
            done(R.string.autolurk_menu_no_channels)
            return@launch
        }
        autoLurk.setEnabled(true)
        StreakWorker.schedule(context, true)
        StreakWorker.runSoon(context)
        done(R.string.autolurk_menu_started)
    }

    fun stop(done: (Int) -> Unit) = viewModelScope.launch {
        autoLurk.setEnabled(false)
        lurk.stopAll(remember = false)
        done(R.string.autolurk_menu_stopped)
    }
}

@Stable
class AutoLurkMenuState internal constructor(internal val vm: AutoLurkMenuViewModel, internal val setup: LurkSetup)

/** Holds the entry's state and shows what starting it may have to ask first ([LurkSetup]). */
@Composable
fun rememberAutoLurkMenu(vm: AutoLurkMenuViewModel = hiltViewModel()): AutoLurkMenuState {
    val setup = rememberLurkSetup()
    return remember(vm, setup) { AutoLurkMenuState(vm, setup) }
}

/** The menu row: Start (the first time with the explanation) or Stop; [close] closes the menu. */
@Composable
fun AutoLurkMenuItem(state: AutoLurkMenuState, close: () -> Unit) {
    val engaged by state.vm.engaged.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AppMenuItem(
        text = { Text(stringResource(if (engaged) R.string.autolurk_menu_stop else R.string.autolurk_menu_start)) },
        leadingIcon = { Icon(if (engaged) Icons.Default.HeadsetOff else Icons.Default.Headphones, null) },
        onClick = {
            close()
            if (engaged) state.vm.stop { toast(context, it) }
            else state.setup.start { state.vm.start { toast(context, it) } }
        },
    )
}

private fun toast(context: Context, text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

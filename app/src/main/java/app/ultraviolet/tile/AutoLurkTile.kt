package app.ultraviolet.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import app.ultraviolet.R
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.BackgroundLurk
import app.ultraviolet.streaks.StreakWorker
import app.ultraviolet.streaks.WatchStreaks
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Quick Settings tile for auto-lurk: the same as the home screen menu's Start / Stop auto-lurk (AutoLurkMenu.kt).
 * On while auto-lurk is on; its subtitle says how many channels it is lurking. Tapping it off stops every lurk and
 * turns the setting off; tapping it on turns it on and checks now. Not yet excluded from battery optimisation (which
 * auto-lurk needs on Android 12+): the system's request opens first, as from the menu.
 */
@AndroidEntryPoint
class AutoLurkTile : TileService() {
    @Inject lateinit var autoLurk: AutoLurk
    @Inject lateinit var streaks: WatchStreaks
    @Inject lateinit var lurk: BackgroundLurk

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    override fun onStartListening() {
        listening?.cancel()
        listening = scope.launch {
            combine(autoLurk.prefs, lurk.sessions) { p, s -> p.enabled to s.size }.collect { (on, lurking) -> show(on, lurking) }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        scope.launch {
            if (autoLurk.current().enabled) {
                autoLurk.setEnabled(false)
                lurk.stopAll(remember = false)
                toast(R.string.autolurk_menu_stopped)
                return@launch
            }
            if (streaks.prefs.first().allChannels.isEmpty()) {
                toast(R.string.autolurk_menu_no_channels)
                return@launch
            }
            autoLurk.setEnabled(true)
            StreakWorker.schedule(applicationContext, true)
            StreakWorker.runSoon(applicationContext)
            toast(R.string.autolurk_menu_started)
            if (!autoLurk.exempt()) openExemptionRequest()
        }
    }

    private fun show(on: Boolean, lurking: Int) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                lurking > 0 -> resources.getQuantityString(R.plurals.tile_autolurk_lurking, lurking, lurking)
                on -> getString(R.string.tile_on)
                else -> getString(R.string.tile_off)
            }
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openExemptionRequest() {
        val intent = AutoLurk.exemptionRequest(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    private fun toast(text: Int) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
}

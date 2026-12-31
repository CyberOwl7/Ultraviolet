package app.ultraviolet

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import app.ultraviolet.language.AppLanguage
import app.ultraviolet.ui.common.panelOverBlack
import app.ultraviolet.ui.common.screensOverBlack
import app.ultraviolet.ui.theme.isDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.settings.AppearanceSettings
import app.ultraviolet.chat.BackgroundChat
import app.ultraviolet.session.SessionStore
import app.ultraviolet.ui.AppNav
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.LocalPip
import app.ultraviolet.ui.common.PipController
import app.ultraviolet.ui.common.ChatLinks
import app.ultraviolet.ui.common.IncomingIntent
import app.ultraviolet.ui.common.TwitchLinks
import app.ultraviolet.ui.theme.UltravioletTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import android.graphics.Color as AndroidColor

/** The navigation bar scrims of `enableEdgeToEdge`'s defaults (button navigation; gesture navigation has none). */
private val LIGHT_SCRIM = AndroidColor.argb(0xE6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = AndroidColor.argb(0x80, 0x1B, 0x1B, 0x1B)

/** On screen for that long without a crash: a restored backup is fine. */
private const val RESTORE_WORKS_MS = 8_000L

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var session: SessionStore
    @Inject lateinit var backgroundChat: BackgroundChat
    @Inject lateinit var appearanceSettings: AppearanceSettings
    @Inject lateinit var playerUi: app.ultraviolet.settings.PlayerUiSettings
    @Inject lateinit var whispers: app.ultraviolet.whispers.Whispers
    @Inject lateinit var drops: app.ultraviolet.drops.Drops
    @Inject lateinit var shouts: app.ultraviolet.shouts.Shouts
    @Inject lateinit var updates: app.ultraviolet.update.AppUpdates
    @Inject lateinit var copies: app.ultraviolet.backup.CopyKeeper
    @Volatile private var backToPip = true
    private val pip by lazy { PipController(this) }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.overrides()?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        intent = IncomingIntent.clean(intent) // before anything reads it
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            // Reopened from Recents after the activity was gone (closed with back on Android 8-11, or the phone was
            // restarted): Android starts it with the intent it was first started with. That link or notification was
            // dealt with then, so the app just opens.
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
                intent = Intent(intent).setAction(Intent.ACTION_MAIN).setData(null).replaceExtras(Bundle())
            }
            intent = sendWebPagesToBrowser(takeVideoLinks(intent))
            whispers.handle(intent) // a whisper notification tapped
            drops.handle(intent) // a drops notification tapped
            shouts.handle(intent) // a Shout notification tapped
            app.ultraviolet.notify.OpenMultiView.handle(intent) // a channel put there from its notification
            showUpdate(intent)
        }
        // The navigation reads the activity's intent when it starts, also after Android recreated the activity.
        intent = IncomingIntent.channelOnly(intent)
        // Read once before the first frame, so a chosen light/dark or colour theme doesn't flash the default.
        val initial = kotlinx.coroutines.runBlocking { appearanceSettings.prefs.first() }
        // Back at the start screen while a stream plays: PiP unless Settings › Picture-in-picture says no. Android's
        // auto-enter does it when it's on for leaving the app (Android 12+); otherwise this callback enters PiP or
        // leaves without it. Added before the content's handlers, so it only gets the back that nothing in the app wants.
        val leave = object : androidx.activity.OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = if (backToPip) pip.enter() else pip.leaveWithoutPip()
        }
        onBackPressedDispatcher.addCallback(this, leave)
        fun follow() {
            leave.isEnabled = pip.enabled && !(backToPip && pip.autoEnter && Build.VERSION.SDK_INT >= 31)
        }
        pip.onEnabledChanged = { follow() }
        lifecycleScope.launch {
            playerUi.prefs.collect { p -> backToPip = p.backToPip; follow() }
        }
        // Up and running for a moment: a backup just restored is one the app works with (backup/PhoneBackup.atStart).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                delay(RESTORE_WORKS_MS)
                withContext(Dispatchers.IO) { copies.backup.worked() }
                awaitCancellation()
            }
        }
        setContent {
            val appearance by appearanceSettings.prefs.collectAsStateWithLifecycle(initial)
            UltravioletTheme(appearance) {
                // Status and navigation bar icons follow the app's light/dark, which may differ from the system's. Over a
                // black strip the status bar's are light in both.
                val dark = MaterialTheme.colorScheme.isDark
                val lightStatusIcons = dark || (screensOverBlack > 0 && !panelOverBlack)
                // Also after a turn: the activity library then sets the icons again for the phone's light or dark, not the app's.
                val configuration = LocalConfiguration.current
                LaunchedEffect(dark, lightStatusIcons, configuration) {
                    enableEdgeToEdge(
                        statusBarStyle = if (lightStatusIcons) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = if (dark) SystemBarStyle.dark(DARK_SCRIM) else SystemBarStyle.light(LIGHT_SCRIM, DARK_SCRIM),
                    )
                }
                CompositionLocalProvider(LocalPip provides pip) {
                    AppNav(session)
                    // About a week in, once: support the creator by lurking their channel (CreatorSupport).
                    val asking = app.ultraviolet.ui.settings.CreatorSupportPrompt()
                    // The first-run intro (ui/onboarding) goes first too.
                    val intro by app.ultraviolet.ui.onboarding.Intro.showing.collectAsStateWithLifecycle()
                    // A newer release on GitHub: a small chip at the top right, once a day at most (AppUpdates), after that question.
                    app.ultraviolet.ui.settings.UpdatePrompt(hold = asking || intro)
                    // Last, so it is drawn over everything; it takes no touches and leaves the video free.
                    app.ultraviolet.ui.newyear.NewYearEffect()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        val clean = IncomingIntent.clean(intent)
        super.onNewIntent(IncomingIntent.channelOnly(sendWebPagesToBrowser(takeVideoLinks(clean))))
        whispers.handle(clean)
        drops.handle(clean)
        shouts.handle(clean)
        app.ultraviolet.notify.OpenMultiView.handle(clean)
        showUpdate(clean)
    }

    /** The update notification tapped: the release notes open even if the update was put off. */
    private fun showUpdate(intent: Intent) {
        if (intent.getBooleanExtra(app.ultraviolet.update.UpdateWorker.EXTRA_SHOW_UPDATE, false)) updates.promptRequested.value = true
    }

    /**
     * A clip or video link (twitch.tv/<channel>/clip/…, clips.twitch.tv/…, twitch.tv/videos/…?t=) opens in the app's
     * player (ExternalVideoLinks), and the app gets the intent without its link: the channel deep link would
     * otherwise take the path for a channel name, or match nothing, and the app just opened.
     */
    private fun takeVideoLinks(intent: Intent): Intent {
        val uri = intent.data
        if (intent.action != Intent.ACTION_VIEW || uri == null) return intent
        val route = ChatLinks.videoRoute(uri.toString()) ?: return intent
        app.ultraviolet.ui.video.ExternalVideoLinks.pending.value = route
        return Intent(intent).setData(null)
    }

    /**
     * A twitch.tv page that isn't a channel (above all twitch.tv/activate, where a login is approved) goes on to the
     * browser, and the app gets the intent without its link so it doesn't open a channel named after the page.
     * These reach the app when it may open twitch.tv links and the browser hands one over mid-login.
     */
    private fun sendWebPagesToBrowser(intent: Intent): Intent {
        val uri = intent.data
        if (intent.action != Intent.ACTION_VIEW || uri == null) return intent
        if (!TwitchLinks.isWebOnly(uri.scheme, uri.host, uri.path)) return intent
        Browser.openOrTell(this, uri)
        return Intent(intent).setData(null)
    }

    // Chat stays connected for a while once the app is out of sight (BackgroundChat). The keep-alive service starts
    // on pause, while the app is still visible: Android doesn't let it start later.
    override fun onStart() {
        super.onStart()
        backgroundChat.policy.shown()
    }

    override fun onResume() {
        super.onResume()
        pip.resume()
        backgroundChat.policy.shown()
        // Back in the full window (PiP activities are paused, never resumed): in case the PiP change wasn't heard.
        app.ultraviolet.ui.common.PipWindow.set(false)
    }

    override fun onPause() {
        super.onPause()
        // Into PiP (automatic on Android 12+, or onUserLeaveHint below) the app stays visible: chat stays connected
        // until the window closes (onStop), and only then does the background clock start.
        if (!isChangingConfigurations) backgroundChat.policy.leaving(pip = isInPictureInPictureMode)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) backgroundChat.policy.hidden()
    }

    // In case PiP is entered only after onPause (Android 12+ auto-enter): the notification then says so too.
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        app.ultraviolet.ui.common.PipWindow.set(isInPictureInPictureMode)
        if (isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            backgroundChat.policy.leaving(pip = true)
        }
    }

    /** Android 8-11 can't enter PiP automatically: do it when the user leaves the app while a stream plays. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pip.enabled && pip.autoEnter) pip.enter()
    }
}

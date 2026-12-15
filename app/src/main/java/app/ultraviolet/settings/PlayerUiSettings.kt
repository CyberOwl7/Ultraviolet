package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.playback.QualityPreference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.playerUiSettings by preferencesDataStore("player_ui")

/** How the video fills the player. */
enum class ResizeMode {
    /** The whole picture, black bars where the shape differs (the default). */
    Fit,
    /** Zoomed to fill the player, the edges cut off. */
    Fill,
    /** Stretched to the player's shape (distorts the picture). */
    Stretch,
}

/** Landscape / fullscreen around a display cutout (notch, camera hole). */
enum class CutoutMode {
    /** The video stays clear of the cutout (the default). */
    Avoid,
    /** The video uses the whole screen, under the cutout too; the controls still stay clear of it. */
    Extend,
}

/** The picture beside the stream in the media notification and on the lock screen. */
enum class NotificationArtwork {
    /** Twitch's preview of the stream: a frame of the video, renewed every few minutes (the default). */
    VideoFrame,
    /** The channel's profile picture. */
    Avatar,
    /** The box art of the stream's category (the channel's picture when the category isn't known). */
    Category,
    None,
}

/** What a gesture on the video does. */
enum class GestureAction {
    None,
    ToggleControls,
    /** Chat beside the video in landscape; in portrait (chat is always under the video) fullscreen instead. */
    ToggleChat,
    ToggleFullscreen,
    PlayPause,
    Mute,
    /** Fit ⇄ Fill. */
    ToggleZoom,
    JumpToLive,
    PictureInPicture,
    /** A clip of the last 30 seconds (needs the Twitch login). */
    Clip,
}

/** Back on the player screen while the stream plays. */
enum class PlayerBackAction {
    /** Into the mini player if it's on (Settings › Playback), else the channel closes and the stream stops (the default). */
    MiniPlayer,
    /** Picture-in-picture (out of the app without a window while lurking muted). */
    Pip,
    /** Out of the app without a window; the stream goes on as "leaving the app" says. */
    Background,
    /** The channel closes and the stream stops. */
    Close,
}

/** What the stream does while the app is out of sight without a picture-in-picture window. */
enum class AwayAction {
    KeepPlaying,
    /** Lurk: muted, lowest quality; still a viewer. */
    Lurk,
    /** Lurk with the sound on: lowest quality, still heard. */
    LurkWithSound,
    /** Paused; plays again at live once back in the app. */
    Pause,
    /** Stopped (nothing loads); starts again at live once back in the app. */
    Stop,
}

/** The player's look and gestures, and the default quality per network. */
data class PlayerUiPrefs(
    val wifiQuality: QualityPreference = QualityPreference.WIFI_DEFAULT,
    val mobileQuality: QualityPreference = QualityPreference.MOBILE_DEFAULT,
    val resizeMode: ResizeMode = ResizeMode.Fit,
    val cutout: CutoutMode = CutoutMode.Avoid,
    val singleTap: GestureAction = GestureAction.ToggleControls,
    val doubleTap: GestureAction = GestureAction.ToggleChat,
    val tripleTap: GestureAction = GestureAction.Clip,
    val longPress: GestureAction = GestureAction.None,
    /** How long to wait for another tap (ms); 0 = Android's own timeout (~300 ms). */
    val tapWindowMs: Int = 0,
    /** How long a press is held to count as a long press (ms); 0 = Android's own (~400 ms). */
    val longPressMs: Int = 0,
    /** How far apart the taps of a double / triple tap may land. */
    val tapArea: TapArea = TapArea.Normal,
    /** A short vibration when a gesture runs its action. */
    val gestureHaptics: Boolean = false,
    /** Swipe down on the video to minimize, up for the stream info. */
    val videoSwipes: Boolean = true,
    /** Back out of the app while a stream plays goes into picture-in-picture (off: the app just goes away). */
    val backToPip: Boolean = true,
    /** Back on the player screen. */
    val playerBack: PlayerBackAction = PlayerBackAction.MiniPlayer,
    /** Leaving the app (Home, recent apps, another app) from the player screen goes into picture-in-picture. */
    val pipLeavingPlayer: Boolean = true,
    /** The same from anywhere else while the mini player plays. */
    val pipLeavingMini: Boolean = true,
    /** Picture-in-picture also while lurking (off: lurking leaves the app without a window). */
    val pipWhileLurking: Boolean = false,
    /** Lurk with sound while in picture-in-picture (lowest quality in the small window). */
    val lurkInPip: Boolean = false,
    /** The stream while the app is out of sight without a window. */
    val away: AwayAction = AwayAction.KeepPlaying,
    /** The same when the screen turns off while the app is shown; null = as [away]. */
    val screenOff: AwayAction? = null,
    /** Closing the picture-in-picture window. */
    val pipClosed: AwayAction = AwayAction.Pause,
    /** Back in the app, lurk that the app switched on by itself ends. */
    val endAutoLurk: Boolean = true,
    val notificationArtwork: NotificationArtwork = NotificationArtwork.VideoFrame,
)

/** How far apart the taps of one double / triple tap may land, in multiples of Android's touch slop. */
enum class TapArea(val slopFactor: Int) { Small(2), Normal(4), Large(8) }

object GestureTiming {
    val TAP_WINDOWS = listOf(0, 150, 200, 250, 300, 400, 500, 700)
    val LONG_PRESSES = listOf(0, 250, 300, 400, 500, 700, 1_000, 1_500)

    /** A stored delay, or Android's [system] one for 0 / out of range. */
    fun resolve(customMs: Int, system: Long): Long = if (customMs in 100..3_000) customMs.toLong() else system
}

@Singleton
class PlayerUiSettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val wifiKey = stringPreferencesKey("quality_wifi")
    private val mobileKey = stringPreferencesKey("quality_mobile")
    private val resizeKey = stringPreferencesKey("resize_mode")
    private val cutoutKey = stringPreferencesKey("cutout")
    private val singleKey = stringPreferencesKey("gesture_single")
    private val doubleKey = stringPreferencesKey("gesture_double")
    private val tripleKey = stringPreferencesKey("gesture_triple")
    private val longKey = stringPreferencesKey("gesture_long")
    private val tapWindowKey = intPreferencesKey("gesture_tap_window_ms")
    private val longPressMsKey = intPreferencesKey("gesture_long_press_ms")
    private val tapAreaKey = stringPreferencesKey("gesture_tap_area")
    private val hapticsKey = booleanPreferencesKey("gesture_haptics")
    private val swipesKey = booleanPreferencesKey("video_swipes")
    private val backPipKey = booleanPreferencesKey("back_to_pip")
    private val artworkKey = stringPreferencesKey("notification_artwork")
    private val playerBackKey = stringPreferencesKey("player_back")
    private val pipPlayerKey = booleanPreferencesKey("pip_leaving_player")
    private val pipMiniKey = booleanPreferencesKey("pip_leaving_mini")
    private val pipLurkingKey = booleanPreferencesKey("pip_while_lurking")
    private val lurkInPipKey = booleanPreferencesKey("lurk_in_pip")
    private val awayKey = stringPreferencesKey("away_action")
    private val screenOffKey = stringPreferencesKey("screen_off_action")
    private val pipClosedKey = stringPreferencesKey("pip_closed_action")
    private val endAutoLurkKey = booleanPreferencesKey("end_auto_lurk")

    val prefs: Flow<PlayerUiPrefs> = context.playerUiSettings.data.map {
        val d = PlayerUiPrefs()
        PlayerUiPrefs(
            wifiQuality = QualityPreference.fromName(it[wifiKey], d.wifiQuality),
            mobileQuality = QualityPreference.fromName(it[mobileKey], d.mobileQuality),
            resizeMode = enumOr(it[resizeKey], d.resizeMode),
            cutout = enumOr(it[cutoutKey], d.cutout),
            singleTap = enumOr(it[singleKey], d.singleTap),
            doubleTap = enumOr(it[doubleKey], d.doubleTap),
            tripleTap = enumOr(it[tripleKey], d.tripleTap),
            longPress = enumOr(it[longKey], d.longPress),
            tapWindowMs = it[tapWindowKey] ?: d.tapWindowMs,
            longPressMs = it[longPressMsKey] ?: d.longPressMs,
            tapArea = enumOr(it[tapAreaKey], d.tapArea),
            gestureHaptics = it[hapticsKey] ?: d.gestureHaptics,
            videoSwipes = it[swipesKey] ?: d.videoSwipes,
            backToPip = it[backPipKey] ?: d.backToPip,
            playerBack = enumOr(it[playerBackKey], d.playerBack),
            pipLeavingPlayer = it[pipPlayerKey] ?: d.pipLeavingPlayer,
            pipLeavingMini = it[pipMiniKey] ?: d.pipLeavingMini,
            pipWhileLurking = it[pipLurkingKey] ?: d.pipWhileLurking,
            lurkInPip = it[lurkInPipKey] ?: d.lurkInPip,
            away = enumOr(it[awayKey], d.away),
            screenOff = AwayAction.entries.firstOrNull { a -> a.name == it[screenOffKey] },
            pipClosed = enumOr(it[pipClosedKey], d.pipClosed),
            endAutoLurk = it[endAutoLurkKey] ?: d.endAutoLurk,
            notificationArtwork = enumOr(it[artworkKey], d.notificationArtwork),
        )
    }.distinctUntilChanged()

    suspend fun setWifiQuality(q: QualityPreference) = context.playerUiSettings.edit { it[wifiKey] = q.name }
    suspend fun setMobileQuality(q: QualityPreference) = context.playerUiSettings.edit { it[mobileKey] = q.name }
    suspend fun setResizeMode(mode: ResizeMode) = context.playerUiSettings.edit { it[resizeKey] = mode.name }
    suspend fun setCutout(mode: CutoutMode) = context.playerUiSettings.edit { it[cutoutKey] = mode.name }

    suspend fun setTapWindow(ms: Int) = context.playerUiSettings.edit { it[tapWindowKey] = ms }
    suspend fun setLongPressTime(ms: Int) = context.playerUiSettings.edit { it[longPressMsKey] = ms }
    suspend fun setTapArea(area: TapArea) = context.playerUiSettings.edit { it[tapAreaKey] = area.name }
    suspend fun setGestureHaptics(on: Boolean) = context.playerUiSettings.edit { it[hapticsKey] = on }
    suspend fun setVideoSwipes(on: Boolean) = context.playerUiSettings.edit { it[swipesKey] = on }
    suspend fun setBackToPip(on: Boolean) = context.playerUiSettings.edit { it[backPipKey] = on }
    suspend fun setPlayerBack(a: PlayerBackAction) = context.playerUiSettings.edit { it[playerBackKey] = a.name }
    suspend fun setPipLeavingPlayer(on: Boolean) = context.playerUiSettings.edit { it[pipPlayerKey] = on }
    suspend fun setPipLeavingMini(on: Boolean) = context.playerUiSettings.edit { it[pipMiniKey] = on }
    suspend fun setPipWhileLurking(on: Boolean) = context.playerUiSettings.edit { it[pipLurkingKey] = on }
    suspend fun setLurkInPip(on: Boolean) = context.playerUiSettings.edit { it[lurkInPipKey] = on }
    suspend fun setAway(a: AwayAction) = context.playerUiSettings.edit { it[awayKey] = a.name }
    /** null: as leaving the app. */
    suspend fun setScreenOff(a: AwayAction?) = context.playerUiSettings.edit { if (a == null) it.remove(screenOffKey) else it[screenOffKey] = a.name }
    suspend fun setPipClosed(a: AwayAction) = context.playerUiSettings.edit { it[pipClosedKey] = a.name }
    suspend fun setEndAutoLurk(on: Boolean) = context.playerUiSettings.edit { it[endAutoLurkKey] = on }
    suspend fun setNotificationArtwork(art: NotificationArtwork) = context.playerUiSettings.edit { it[artworkKey] = art.name }

    suspend fun setGesture(gesture: Gesture, action: GestureAction) {
        val key = when (gesture) {
            Gesture.SingleTap -> singleKey
            Gesture.DoubleTap -> doubleKey
            Gesture.TripleTap -> tripleKey
            Gesture.LongPress -> longKey
        }
        context.playerUiSettings.edit { it[key] = action.name }
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback
}

enum class Gesture { SingleTap, DoubleTap, TripleTap, LongPress }

fun PlayerUiPrefs.actionFor(gesture: Gesture): GestureAction = when (gesture) {
    Gesture.SingleTap -> singleTap
    Gesture.DoubleTap -> doubleTap
    Gesture.TripleTap -> tripleTap
    Gesture.LongPress -> longPress
}

/** Whether picture-in-picture is offered with these stream choices: not while lurking muted, unless Settings says so. */
fun PlayerUiPrefs.pipAllowed(lurking: Boolean, lurkSound: Boolean): Boolean = !lurking || lurkSound || pipWhileLurking

/** What the stream does on leaving the app without a window: the screen-off choice when the screen went off. */
fun PlayerUiPrefs.awayAction(screenOff: Boolean): AwayAction = if (screenOff) this.screenOff ?: away else away

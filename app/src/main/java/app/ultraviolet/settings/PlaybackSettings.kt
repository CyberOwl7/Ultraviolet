package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.playback.StreamLevel
import app.ultraviolet.session.TokenCipher
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.playback.CatchUp
import app.ultraviolet.twitch.playback.HttpProxy
import app.ultraviolet.twitch.playback.LatencyMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.playbackSettings by guardedDataStore("playback")

/** How the player behaves: latency, catching up, the stats boxes, the mini player and lurk mode. */
data class PlaybackPrefs(
    /** Stay as close to live as possible (Twitch's prefetch segments, a short target). */
    val lowLatency: Boolean = true,
    /**
     * The fastest it plays to catch up when playback fell behind (1-1.5; 1 = never faster). The speed itself is
     * stepless: proportional to how far behind it is, up to this.
     */
    val catchUpSpeed: Float = CatchUp.DEFAULT_MAX_SPEED,
    /** The latency / buffer / speed boxes next to chat. */
    val showStats: Boolean = true,
    /** The channel screen at its least: no event bars, stats, pop-ups or notices in chat (the player's menu). */
    val focus: Boolean = false,
    /** Leaving a stream keeps it playing in a small window over the rest of the app. */
    val miniPlayer: Boolean = true,
    /** Lurk mode folds the video away (chat gets the room); audio stays muted either way. */
    val lurkCollapses: Boolean = true,
    /**
     * Chat beside the video in landscape and on tablets (off: full screen without chat): the last choice made with
     * the player's chat button, so every stream opens that way, also after minimising.
     */
    val chatInLandscape: Boolean = true,
    /**
     * The streams' own volume (on top of the phone's media volume; over 1 is a boost, see StreamLevel): for channels
     * without one of their own (ChannelPlayback), or as last set with the player's slider when those aren't kept.
     */
    val volume: Float = 1f,
    /**
     * Pause when another app plays sound (a call, music, a video): Android's audio focus. Off (the default): the
     * stream keeps playing alongside it (and no longer pauses other apps either); calls still pause it (CallPause).
     */
    val pauseForOtherAudio: Boolean = false,
    /** "Stream Token": ask for the stream's token and playlist as Xtra does (TokenStyle.Experimental), on by default. */
    val experimentalToken: Boolean = true,
    /** With [experimentalToken]: ask for AV1 too (Twitch doesn't serve it at the moment). */
    val experimentalAv1: Boolean = false,
    /**
     * Grab an integrity token from Twitch's page when Twitch asks for one (IntegrityGrabber): for the stream token
     * (either token style) and follow, unfollow, bonus claims and redeems. Its key predates the wider use.
     */
    val autoIntegrity: Boolean = true,
    /** Report minutes watched to Twitch as its web player does (WatchReporter), on by default. */
    val reportMinutesWatched: Boolean = true,
    /** With [experimentalToken]: ask for the token through [tokenProxy]. */
    val tokenProxyEnabled: Boolean = false,
    val tokenProxyHost: String = "",
    val tokenProxyPort: Int? = null,
    val tokenProxyUser: String = "",
    val tokenProxyPassword: String = "",
) {
    val latencyMode: LatencyMode get() = if (lowLatency) LatencyMode.Low else LatencyMode.Normal

    /** The token proxy when it is on and its address is complete; null otherwise. */
    val tokenProxy: HttpProxy?
        get() = if (tokenProxyEnabled && HttpProxy.isValid(tokenProxyHost, tokenProxyPort)) {
            HttpProxy(tokenProxyHost.trim(), tokenProxyPort!!, tokenProxyUser.ifBlank { null }, tokenProxyPassword.ifEmpty { null })
        } else null

    override fun toString() = "PlaybackPrefs(..., tokenProxy=$tokenProxy)"
}

@Singleton
class PlaybackSettings @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: TokenCipher,
) {
    private val lowLatencyKey = booleanPreferencesKey("low_latency")
    private val speedKey = floatPreferencesKey("catch_up_speed")
    private val statsKey = booleanPreferencesKey("show_stats")
    private val focusKey = booleanPreferencesKey("focus")
    private val miniKey = booleanPreferencesKey("mini_player")
    private val chatInLandscapeKey = booleanPreferencesKey("chat_in_landscape")
    private val lurkCollapseKey = booleanPreferencesKey("lurk_collapses")
    private val volumeKey = floatPreferencesKey("volume")
    private val audioFocusKey = booleanPreferencesKey("pause_for_other_audio")
    private val experimentalTokenKey = booleanPreferencesKey("experimental_token")
    private val experimentalAv1Key = booleanPreferencesKey("experimental_av1")
    private val autoIntegrityKey = booleanPreferencesKey("experimental_integrity")
    private val minutesWatchedKey = booleanPreferencesKey("report_minutes_watched")
    private val tokenProxyKey = booleanPreferencesKey("token_proxy")
    private val tokenProxyHostKey = stringPreferencesKey("token_proxy_host")
    private val tokenProxyPortKey = intPreferencesKey("token_proxy_port")
    private val tokenProxyUserKey = stringPreferencesKey("token_proxy_user")
    /** Encrypted with [TokenCipher], like the login. */
    private val tokenProxyPasswordKey = stringPreferencesKey("token_proxy_password")

    val prefs: Flow<PlaybackPrefs> = context.playbackSettings.data.map {
        val d = PlaybackPrefs()
        PlaybackPrefs(
            lowLatency = it[lowLatencyKey] ?: d.lowLatency,
            catchUpSpeed = (it[speedKey] ?: d.catchUpSpeed).coerceIn(1f, CatchUp.MAX_SPEED_LIMIT),
            showStats = it[statsKey] ?: d.showStats,
            focus = it[focusKey] ?: d.focus,
            miniPlayer = it[miniKey] ?: d.miniPlayer,
            lurkCollapses = it[lurkCollapseKey] ?: d.lurkCollapses,
            chatInLandscape = it[chatInLandscapeKey] ?: d.chatInLandscape,
            volume = StreamLevel.clamp(it[volumeKey] ?: d.volume),
            pauseForOtherAudio = it[audioFocusKey] ?: d.pauseForOtherAudio,
            experimentalToken = it[experimentalTokenKey] ?: d.experimentalToken,
            experimentalAv1 = it[experimentalAv1Key] ?: d.experimentalAv1,
            autoIntegrity = it[autoIntegrityKey] ?: d.autoIntegrity,
            reportMinutesWatched = it[minutesWatchedKey] ?: d.reportMinutesWatched,
            tokenProxyEnabled = it[tokenProxyKey] ?: d.tokenProxyEnabled,
            tokenProxyHost = it[tokenProxyHostKey] ?: d.tokenProxyHost,
            tokenProxyPort = it[tokenProxyPortKey],
            tokenProxyUser = it[tokenProxyUserKey] ?: d.tokenProxyUser,
            tokenProxyPassword = it[tokenProxyPasswordKey]?.let(cipher::decrypt) ?: d.tokenProxyPassword,
        )
    }.distinctUntilChanged()

    suspend fun setLowLatency(on: Boolean) = context.playbackSettings.edit { it[lowLatencyKey] = on }
    suspend fun setCatchUpSpeed(speed: Float) =
        context.playbackSettings.edit { it[speedKey] = CatchUp.quantize(speed.coerceIn(1f, CatchUp.MAX_SPEED_LIMIT)) }
    suspend fun setShowStats(on: Boolean) = context.playbackSettings.edit { it[statsKey] = on }

    /** A new install: no stats boxes under the video, unless that was already chosen. */
    suspend fun startWithoutStats() = context.playbackSettings.edit { if (statsKey !in it) it[statsKey] = false }
    suspend fun setFocus(on: Boolean) = context.playbackSettings.edit { it[focusKey] = on }
    suspend fun setChatInLandscape(on: Boolean) = context.playbackSettings.edit { it[chatInLandscapeKey] = on }
    suspend fun setMiniPlayer(on: Boolean) = context.playbackSettings.edit { it[miniKey] = on }
    suspend fun setVolume(volume: Float) = context.playbackSettings.edit { it[volumeKey] = StreamLevel.clamp(volume) }
    suspend fun setPauseForOtherAudio(on: Boolean) = context.playbackSettings.edit { it[audioFocusKey] = on }
    suspend fun setLurkCollapses(on: Boolean) = context.playbackSettings.edit { it[lurkCollapseKey] = on }
    suspend fun setExperimentalToken(on: Boolean) = context.playbackSettings.edit { it[experimentalTokenKey] = on }
    suspend fun setExperimentalAv1(on: Boolean) = context.playbackSettings.edit { it[experimentalAv1Key] = on }
    suspend fun setAutoIntegrity(on: Boolean) = context.playbackSettings.edit { it[autoIntegrityKey] = on }
    suspend fun setReportMinutesWatched(on: Boolean) = context.playbackSettings.edit { it[minutesWatchedKey] = on }
    suspend fun setTokenProxyEnabled(on: Boolean) = context.playbackSettings.edit { it[tokenProxyKey] = on }
    suspend fun setTokenProxy(host: String, port: Int?, user: String, password: String) = context.playbackSettings.edit {
        it[tokenProxyHostKey] = host.trim()
        if (port != null) it[tokenProxyPortKey] = port else it.remove(tokenProxyPortKey)
        it[tokenProxyUserKey] = user.trim()
        if (password.isNotEmpty()) it[tokenProxyPasswordKey] = cipher.encrypt(password) else it.remove(tokenProxyPasswordKey)
    }
}

package app.ultraviolet.streaks

import androidx.media3.common.Player
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.spade.MinuteWatched
import app.ultraviolet.twitch.spade.MinuteWatched.Moment
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * While a past broadcast or clip plays to save a missed watch streak, tells Twitch that the twitch.tv account watches it,
 * as the web player does: its reports to spade ([MinuteWatched]), and for a past broadcast also how far it was watched
 * ([ViewerGql.videoViewed]). Under the same setting as the reports for live streams ([WatchReporter]), and like those only
 * with the twitch.tv login and for time that really played. Whether Twitch then counts the save, only its answer afterwards
 * tells (StreakWorker asks).
 */
@Singleton
class ReplayReporter @Inject constructor(
    private val settings: PlaybackSettings,
    private val webLogin: WebLoginStore,
    private val live: WatchReporter,
    private val directory: ChannelDirectory,
    private val spade: MinuteWatched,
    private val gql: ViewerGql,
) {
    /**
     * Runs [block], which plays [login]'s past broadcast [videoId], or the clip [clipSlug] with the number [videoId], in
     * [player], and reports it meanwhile. The reports never hold up or fail [block]. Main thread.
     */
    suspend fun <T> during(login: String, videoId: String?, clipSlug: String?, player: Player, block: suspend () -> T): T = coroutineScope {
        val reports = launch { catching { report(login, videoId, clipSlug, player) } }
        try {
            block()
        } finally {
            reports.cancel()
        }
    }

    /** Reports until cancelled, or returns when there is nobody to report for. */
    suspend fun report(login: String, videoId: String?, clipSlug: String?, player: Player): Unit = coroutineScope {
        val account = webLogin.login.value
        if (videoId == null || login.isBlank() || account == null || !settings.prefs.first().reportMinutesWatched) return@coroutineScope
        val userId = live.userId(account) ?: return@coroutineScope
        val channelId = catching { directory.user(login)?.id }.getOrNull() ?: return@coroutineScope
        val replay = MinuteWatched.Replay(userId, channelId, login, videoId, clipSlug, sessionId = UUID.randomUUID().toString().replace("-", ""))
        val log = Sent()
        var played = 0
        // Twitch refused how far it was watched: not asked again and again while this video plays.
        var viewed = clipSlug == null
        while (true) {
            if (player.isPlaying) {
                val position = player.currentPosition / 1000
                val seconds = played
                moments(seconds, clip = clipSlug != null).forEach { moment -> launch { log.add(spade.send(replay, moment, position, seconds)) } }
                if (viewed && seconds > 0 && seconds % VIEWED_EVERY_S == 0) launch {
                    gql.videoViewed(userId, videoId, position.toInt())?.let { reason ->
                        if (viewed) DebugLog.warn(TAG, "Streak save: Twitch didn't take how far it was watched (${DebugLog.reason(reason)})")
                        viewed = false
                    }
                }
                played++
            }
            delay(1_000)
        }
    }

    /** One log line for the first report that got through and one for the first that didn't. */
    private class Sent {
        private var sent = false
        private var failed = false

        fun add(result: MinuteWatched.Result) {
            if (result is MinuteWatched.Result.Sent) {
                if (!sent) DebugLog.log(TAG, "Streak save: reported to Twitch as watched (HTTP ${result.status})")
                sent = true
            } else {
                if (!failed) DebugLog.warn(TAG, "Streak save: report to Twitch failed (${DebugLog.reason(result.toString())})")
                failed = true
            }
        }
    }

    internal companion object {
        private const val TAG = "streaks"

        /** The web player says this often how far a past broadcast was watched. */
        private const val VIEWED_EVERY_S = 20

        /** What the web player reports once a video or [clip] has played for [played] seconds. */
        fun moments(played: Int, clip: Boolean): List<Moment> = buildList {
            if (played == 0) add(Moment.Start)
            if (played == 5 || played == 15 || played == 45) add(Moment.Seconds)
            if (played % 60 == if (clip) 9 else 15) add(Moment.Minute)
        }
    }
}

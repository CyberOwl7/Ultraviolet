package app.ultraviolet.streaks

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.live.LiveChannelEvents
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.QuietHours
import app.ultraviolet.notify.QuietMode
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.PlayingChannel
import app.ultraviolet.session.Account
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.live.LiveEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.time.Instant
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user kept a watch streak: Twitch pays its bonus as a `points-earned` event with reason `WATCH_STREAK` on the
 * viewer's points topic (needs the twitch.tv web login). While something plays, the app listens for it, remembers it
 * for the channel's points row ([WatchStreaks.recordKept]), puts a card in that channel's chat ([chatEvents]) and,
 * if the user asked for it (Settings › Watch streak), shows a notification (quiet hours apply). The bonus doesn't say the
 * streak's length; that is known only from a milestone the user shared in chat.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class StreakEarned @Inject constructor(
    @ApplicationContext private val context: Context,
    private val live: LiveChannelEvents,
    private val streaks: WatchStreaks,
    private val nowPlaying: NowPlaying,
    private val multi: app.ultraviolet.multi.MultiStreams,
    private val directory: ChannelDirectory,
    private val session: SessionStore,
    private val notificationPrefs: NotificationPrefs,
    private val gql: app.ultraviolet.twitch.publicapi.ViewerGql,
    @AppScope scope: CoroutineScope,
) {
    private val notices = MutableSharedFlow<Pair<String, ChatEvent.Notice>>(extraBufferCapacity = 8)

    init {
        // Only while a stream plays (screen, mini player, background lurk or multi-view): that's when Twitch pays the bonus.
        combine(nowPlaying.channel, multi.playing) { single, tiles -> single != null || tiles }.distinctUntilChanged()
            .flatMapLatest { playing -> if (playing) live.userPoints() else emptyFlow() }
            .onEach { e -> if (e is LiveEvent.PointsEarned && isStreakBonus(e)) earned(e) }
            .launchIn(scope)
    }

    /** The "you kept your watch streak" card for [channelId]'s chat, as it happens (nothing is replayed). */
    fun chatEvents(channelId: String): Flow<ChatEvent> = notices.filter { it.first == channelId }.map { it.second }

    private suspend fun earned(e: LiveEvent.PointsEarned) {
        if (!activeStreak(e)) return
        val now = System.currentTimeMillis()
        DebugLog.log(TAG, "Watch streak bonus: +${e.amount} in channel ${e.channelId} (balance ${e.balance ?: "?"})")
        streaks.recordKept(e.channelId, now)
        notices.tryEmit(e.channelId to notice(e, session.account, now, context.getString(R.string.streak_kept_chat, e.amount)))
        if (streaks.prefs.first().notifyKept) notify(e, playingIn(e.channelId))
    }

    /**
     * Whether [e] is a real streak bonus: Twitch sends the event in some channels with watch streaks turned off
     * (chromuchromu: "kept, +300", but no points came and Twitch's own app shows no streak there). A bonus is paid
     * only for a streak that goes on (2 streams or more), so one already exists: Twitch's count here (its read leaves
     * out suspended streaks), or one known from before (one odd "no streak" answer doesn't drop a real bonus). Can't
     * ask (no answer, an error): taken as before.
     */
    private suspend fun activeStreak(e: LiveEvent.PointsEarned): Boolean {
        val twitch = try {
            gql.watchStreak(e.channelId)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.warn(TAG, "Watch streak bonus (+${e.amount}): couldn't check the streak (${t.javaClass.simpleName}), taken as is")
            return true
        }
        if (twitch == null) return true // no web login, or the answer says nothing about the viewer
        if (twitch.count > 0 || (streaks.streak(e.channelId).first()?.count ?: 0) > 0) return true
        DebugLog.log(TAG, "Watch streak bonus event ignored (+${e.amount} in channel ${e.channelId}, balance ${e.balance ?: "?"}): Twitch shows no active streak in that channel (streaks off there?)")
        return false
    }

    /** The playing channel, if it is [channelId] (the bonus nearly always comes for it). */
    private suspend fun playingIn(channelId: String): PlayingChannel? {
        val playing = nowPlaying.channel.value ?: return null
        return playing.takeIf { runCatching { directory.user(it.login)?.id }.getOrNull() == channelId }
    }

    private suspend fun notify(e: LiveEvent.PointsEarned, channel: PlayingChannel?) {
        val canPost = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!canPost) return
        val prefs = notificationPrefs.current()
        val cal = Calendar.getInstance()
        if (prefs.quietMode != QuietMode.Off &&
            QuietHours.contains(prefs.quietStart, prefs.quietEnd, cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE))
        ) {
            DebugLog.log(TAG, "Watch streak notification held back: quiet hours")
            return
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.streak_kept_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(
                if (channel != null) context.getString(R.string.streak_kept_title, channel.displayName)
                else context.getString(R.string.streak_kept_title_any),
            )
            .setContentText(context.getString(R.string.streak_kept_text, e.amount))
            .setAutoCancel(true)
        if (channel != null) builder.setContentIntent(StreakWorker.open(context, channel.login, lurk = false))
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(("streak-kept:${e.channelId}").hashCode(), builder.build())
    }

    companion object {
        private const val TAG = "streaks"
        private const val CHANNEL_ID = "watch_streak_kept"
        const val REASON = "WATCH_STREAK"

        fun isStreakBonus(e: LiveEvent.PointsEarned): Boolean = e.reason.equals(REASON, ignoreCase = true)

        /**
         * The chat card (a watch streak notice from the user, with Twitch's bonus as `reward`). No `milestone`: it
         * shows [text] and isn't taken for a shared streak count (see WatchStreaks.observe).
         */
        fun notice(e: LiveEvent.PointsEarned, me: Account?, atMillis: Long, text: String): ChatEvent.Notice = ChatEvent.Notice(
            id = "uv-streak-kept-${e.channelId}-$atMillis",
            kind = "viewermilestone",
            text = text,
            userMessage = null,
            info = NoticeInfo(
                NoticeCategory.WATCH_STREAK,
                channelId = e.channelId,
                userId = me?.userId.orEmpty(),
                login = me?.login.orEmpty(),
                displayName = me?.displayName.orEmpty(),
                timestamp = Instant.ofEpochMilli(atMillis).toString(),
                params = mapOf("category" to "watch-streak", "reward" to e.amount.toString(), "kept" to "1"),
            ),
        )
    }
}

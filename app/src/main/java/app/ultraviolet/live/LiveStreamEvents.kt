package app.ultraviolet.live

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.LiveExtraTopics
import app.ultraviolet.twitch.live.LiveExtrasParser
import app.ultraviolet.twitch.live.LiveTopics
import app.ultraviolet.twitch.live.PlaybackEvent
import app.ultraviolet.twitch.live.RaidEvent
import app.ultraviolet.twitch.live.Shoutout
import app.ultraviolet.twitch.live.TopicSignal
import app.ultraviolet.twitch.live.onDeviceClock
import app.ultraviolet.twitch.live.watch
import app.ultraviolet.twitch.playback.ServerClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The stream side of Hermes for the channel screen: raids out of the channel, shoutouts it gives, the live viewer
 * count, stream up/down, ad breaks the broadcaster starts, and (for moderators' pin banner) whether pin changes arrive live. Everything is
 * quiet when Settings › Live events is off, so callers keep their polling then.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LiveStreamEvents @Inject constructor(
    private val hermes: HermesClient,
    private val prefs: LiveEventsPrefs,
    private val clock: ServerClock,
) {
    /** Raids out of [channelId], their start in the phone's time (Twitch's, where the phone's clock is off). */
    fun raids(channelId: String): Flow<RaidEvent> = topic(LiveExtraTopics.raid(channelId)).mapNotNull { s ->
        val m = s as? TopicSignal.Message ?: return@mapNotNull null
        LiveExtrasParser.raid(m.type, m.payload).also { if (it == null) unhandled("raid", m.type) }?.onDeviceClock(clock.deviceAheadMs ?: 0L)
    }

    /** Shoutouts given in [channelId], for chat (see LiveExtraTopics.shoutout). */
    fun shoutouts(channelId: String): Flow<Shoutout> = topic(LiveExtraTopics.shoutout(channelId)).mapNotNull { s ->
        val m = s as? TopicSignal.Message ?: return@mapNotNull null
        LiveExtrasParser.shoutout(m.type, m.payload).also { if (it == null) unhandled("shoutout", m.type) }
    }

    fun playback(channelId: String): Flow<PlaybackEvent> = topic(LiveExtraTopics.playback(channelId)).mapNotNull { s ->
        val m = s as? TopicSignal.Message ?: return@mapNotNull null
        LiveExtrasParser.playback(m.type, m.payload).also { if (it == null && m.type !in IGNORED_PLAYBACK) unhandled("playback", m.type) }
    }

    /** Pin changes of [channelId] with whether they arrive live; just `Live(false)` when live events are off. */
    fun pins(channelId: String): Flow<TopicSignal> = topic(LiveTopics.pins(channelId))

    private fun topic(topic: String): Flow<TopicSignal> = prefs.enabled.flatMapLatest { on ->
        when {
            topic.endsWith('.') -> emptyFlow()
            on -> hermes.watch(topic)
            else -> flowOf(TopicSignal.Live(false))
        }
    }

    private fun unhandled(kind: String, type: String) = DebugLog.log(TAG, "Unhandled $kind message: ${type.take(40)}")

    private companion object {
        const val TAG = "live"

        /** `video-playback-by-id` types seen or documented and not used. */
        val IGNORED_PLAYBACK = setOf("tos-strike", "watchparty-vod", "stream-chat-room-update")
    }
}

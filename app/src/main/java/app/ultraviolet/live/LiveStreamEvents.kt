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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.JsonObject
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
    fun raids(channelId: String): Flow<RaidEvent> =
        parsed(LiveExtraTopics.raid(channelId), "raid", LiveExtrasParser::raid).map { it.onDeviceClock(clock.deviceAheadMs ?: 0L) }

    /** Shoutouts given in [channelId], for chat (LiveChannelEvents.chatEvents; see LiveExtraTopics.shoutout). */
    fun shoutouts(channelId: String): Flow<Shoutout> = parsed(LiveExtraTopics.shoutout(channelId), "shoutout", LiveExtrasParser::shoutout)

    fun playback(channelId: String): Flow<PlaybackEvent> = parsed(LiveExtraTopics.playback(channelId), "playback", LiveExtrasParser::playback)

    /** Pin changes of [channelId] with whether they arrive live; just `Live(false)` when live events are off. */
    fun pins(channelId: String): Flow<TopicSignal> = topic(LiveTopics.pins(channelId))

    /** The messages of [topic] as [parse] reads them; ones it doesn't know are named in the debug log, as [kind]. */
    private fun <T : Any> parsed(topic: String, kind: String, parse: (type: String, payload: JsonObject) -> T?): Flow<T> = topic(topic).mapNotNull { s ->
        val m = s as? TopicSignal.Message ?: return@mapNotNull null
        parse(m.type, m.payload).also { if (it == null && m.type !in IGNORED) DebugLog.log(TAG, "Unhandled $kind message: ${m.type.take(40)}") }
    }

    private fun topic(topic: String): Flow<TopicSignal> = prefs.enabled.flatMapLatest { on ->
        when {
            topic.endsWith('.') -> emptyFlow()
            on -> hermes.watch(topic)
            else -> flowOf(TopicSignal.Live(false))
        }
    }

    private companion object {
        const val TAG = "live"

        /** `video-playback-by-id` types seen or documented and not used. */
        val IGNORED = setOf("tos-strike", "watchparty-vod", "stream-chat-room-update")
    }
}

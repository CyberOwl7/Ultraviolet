package app.ultraviolet.twitch.live

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** More Hermes topics a viewer reads (see [LiveTopics]); both accepted anonymously when tried on 2026-11-25 and -26. */
object LiveExtraTopics {
    /** Raids *out of* the channel: countdown, go, cancel. */
    fun raid(channelId: String) = "raid.$channelId"

    /** Viewer count (about every 30 s), stream up/down, ad breaks the broadcaster runs. */
    fun playback(channelId: String) = "video-playback-by-id.$channelId"

    /**
     * Shoutouts the channel gives (`/shoutout`): Twitch's chat shows them, but neither EventSub chat nor IRC carries
     * them (EventSub's `channel.shoutout.create` is for the broadcaster and moderators only). Not yet tried on Hermes.
     */
    fun shoutout(channelId: String) = "shoutout.$channelId"
}

/** A shoutout given in the channel: to whom, and by whom (the broadcaster or a moderator). */
data class Shoutout(
    val id: String,
    val targetId: String,
    val targetLogin: String,
    val targetName: String,
    /** The target's picture at 70×70 (Twitch sends a template with `%s` for the size). */
    val targetAvatar: String,
    val byLogin: String,
)

/** A raid the channel is about to send (or sent): where to, with how many, and when it goes on its own. */
data class Raid(
    val id: String,
    val sourceId: String,
    val targetId: String,
    val targetLogin: String,
    val targetName: String,
    val targetAvatar: String,
    /** Viewers going along (it grows during the countdown). */
    val viewers: Int,
    /** When the raid was started (epoch ms), if Twitch said. */
    val createdAtMillis: Long?,
    /** Seconds after [createdAtMillis] at which the raid goes by itself (90 when seen), unless "Raid now" is used. */
    val forceAfterSeconds: Int?,
) {
    /** When it goes by itself (epoch ms), or null when unknown. */
    val goesAtMillis: Long? get() = if (createdAtMillis != null && forceAfterSeconds != null) createdAtMillis + forceAfterSeconds * 1000L else null
}

sealed interface RaidEvent {
    val raid: Raid

    /** The countdown runs (sent about once a second with the current viewer count). */
    data class Update(override val raid: Raid) : RaidEvent

    /** The raid went (sent a few times in a row). */
    data class Go(override val raid: Raid) : RaidEvent

    /** The broadcaster called it off. */
    data class Cancelled(override val raid: Raid) : RaidEvent
}

/** This event with its raid's start in the time of a device whose clock is [aheadMs] ahead of Twitch's, for a countdown. */
fun RaidEvent.onDeviceClock(aheadMs: Long): RaidEvent {
    if (aheadMs == 0L) return this
    val shifted = raid.copy(createdAtMillis = raid.createdAtMillis?.plus(aheadMs))
    return when (this) {
        is RaidEvent.Update -> copy(raid = shifted)
        is RaidEvent.Go -> copy(raid = shifted)
        is RaidEvent.Cancelled -> copy(raid = shifted)
    }
}

/** What `video-playback-by-id` says about the stream. [serverTimeMillis] is Twitch's clock. */
sealed interface PlaybackEvent {
    val serverTimeMillis: Long?

    data class ViewCount(val viewers: Int, override val serverTimeMillis: Long?) : PlaybackEvent
    data class StreamUp(override val serverTimeMillis: Long?) : PlaybackEvent
    data class StreamDown(override val serverTimeMillis: Long?) : PlaybackEvent

    /** The broadcaster started an ad break of [lengthSeconds] ([scheduled]: by the ad schedule, not by hand). */
    data class Commercial(val lengthSeconds: Int, val scheduled: Boolean, override val serverTimeMillis: Long?) : PlaybackEvent
}

/**
 * Reads the raid and playback topics. Shapes as received from Hermes on 2026-11-26 (fixtures in the tests):
 * `raid_update_v2` / `raid_go_v2` `{raid:{id, source_id, target_id, target_login, target_display_name,
 * target_profile_image, viewer_count, raid_created_at (s), force_raid_now_seconds, ...}}`; `viewcount {viewers,
 * server_time}`, `stream-down {server_time}`, `commercial {length, scheduled, server_time}`. `raid_cancel_v2` and
 * `stream-up` weren't seen while listening; their names come from twitch4j's PubSub models, and they carry the same
 * fields. Anything unknown or malformed gives null.
 */
object LiveExtrasParser {
    fun raid(type: String, payload: JsonObject): RaidEvent? = runCatching {
        val r = payload.obj("raid") ?: return null
        val raid = Raid(
            id = r.str("id") ?: return null,
            sourceId = r.str("source_id").orEmpty(),
            targetId = r.str("target_id") ?: return null,
            targetLogin = r.str("target_login")?.takeIf { it.isNotBlank() } ?: return null,
            targetName = r.str("target_display_name")?.ifBlank { null } ?: r.str("target_login").orEmpty(),
            targetAvatar = r.str("target_profile_image").orEmpty(),
            viewers = r.number("viewer_count")?.toInt() ?: 0,
            createdAtMillis = LiveEventParser.millis(r["raid_created_at"]),
            forceAfterSeconds = r.number("force_raid_now_seconds")?.toInt()?.takeIf { it > 0 },
        )
        when (type) {
            "raid_update_v2", "raid_update" -> RaidEvent.Update(raid)
            "raid_go_v2", "raid_go" -> RaidEvent.Go(raid)
            "raid_cancel_v2", "raid_cancel" -> RaidEvent.Cancelled(raid)
            else -> null
        }
    }.getOrNull()

    /**
     * The `shoutout` topic: `create {data:{broadcasterUserID, targetUserID, targetLogin, targetUserDisplayName,
     * targetUserProfileImageURL ("…profile_image-%s.jpeg"), sourceUserID, sourceLogin, shoutoutID, …}}`, as in
     * twitch4j's PubSub model (CreateShoutoutData and its test). Not seen live here yet.
     */
    fun shoutout(type: String, payload: JsonObject): Shoutout? = runCatching {
        if (type != "create") return null
        val d = payload.obj("data") ?: return null
        val login = d.str("targetLogin")?.takeIf { it.isNotBlank() } ?: return null
        Shoutout(
            id = d.str("shoutoutID")?.ifBlank { null } ?: "${d.str("targetUserID").orEmpty()}-$login",
            targetId = d.str("targetUserID").orEmpty(),
            targetLogin = login,
            targetName = d.str("targetUserDisplayName")?.ifBlank { null } ?: login,
            targetAvatar = d.str("targetUserProfileImageURL").orEmpty().replace("%s", "70x70"),
            byLogin = d.str("sourceLogin").orEmpty(),
        )
    }.getOrNull()

    fun playback(type: String, payload: JsonObject): PlaybackEvent? = runCatching {
        val at = LiveEventParser.millis(payload["server_time"])
        when (type) {
            "viewcount" -> payload.number("viewers")?.let { PlaybackEvent.ViewCount(it.toInt().coerceAtLeast(0), at) }
            "stream-up" -> PlaybackEvent.StreamUp(at)
            "stream-down" -> PlaybackEvent.StreamDown(at)
            "commercial" -> payload.number("length")?.toInt()?.takeIf { it > 0 }?.let {
                PlaybackEvent.Commercial(it, payload.bool("scheduled") == true, at)
            }
            else -> null
        }
    }.getOrNull()

    /** A number sent as a number or as text (`target_viewer_count` comes as "81"). */
    private fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.let { p ->
        p.longOrNull ?: p.doubleOrNull?.toLong() ?: p.content.trim().toLongOrNull()
    }
}

/** What [watch] emits: whether the topic is being delivered right now, and its messages. */
sealed interface TopicSignal {
    /** True while the socket is connected and Twitch accepted the topic on it; false when either isn't so. */
    data class Live(val on: Boolean) : TopicSignal
    data class Message(val type: String, val payload: JsonObject) : TopicSignal
}

/**
 * [HermesClient.topic] plus whether it is live, so a caller can fall back to polling while it isn't (no socket,
 * reconnecting, refused). Emits [TopicSignal.Live] only on changes, starting with false.
 */
fun HermesClient.watch(topic: String, auth: Boolean = false): Flow<TopicSignal> = flow {
    var connected = false
    var accepted = false
    var last: Boolean? = null
    suspend fun publish() {
        val on = connected && accepted
        if (on != last) {
            last = on
            emit(TopicSignal.Live(on))
        }
    }
    publish()
    merge(status.map { it as Any }, topic(topic, auth).map { it as Any }).collect { e ->
        when (e) {
            is HermesStatus -> {
                connected = e is HermesStatus.Connected
                // A new socket subscribes again; until Twitch says so, the topic isn't live.
                if (!connected) accepted = false
                publish()
            }
            is HermesEvent.Subscribed -> { accepted = true; publish() }
            is HermesEvent.Refused -> { accepted = false; publish() }
            is HermesEvent.Message -> emit(TopicSignal.Message(e.type, e.payload))
        }
    }
}

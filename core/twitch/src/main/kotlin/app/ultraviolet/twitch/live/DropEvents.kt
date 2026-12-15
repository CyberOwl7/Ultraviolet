package app.ultraviolet.twitch.live

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The viewer's drops topic on Hermes (`user-drop-events.<userId>`, needs the twitch.tv web login), as open-source
 * drop tools read it (DevilXD's TwitchDropsMiner, 2026-12): `drop-progress` once a minute while a drop is earned,
 * `drop-claim` when one is earned and can be claimed. Not seen from this project with a real account.
 */
sealed interface DropEvent {
    val dropId: String
    val channelId: String?

    /** [currentMinutes] of [requiredMinutes] watched toward [dropId], in [channelId]. */
    data class Progress(override val dropId: String, override val channelId: String?, val currentMinutes: Int, val requiredMinutes: Int) : DropEvent

    /** [dropId] is earned: claim it with [instanceId]. */
    data class Claimable(override val dropId: String, override val channelId: String?, val instanceId: String) : DropEvent
}

object DropEvents {
    fun topic(userId: String) = "user-drop-events.$userId"

    /** One message of the topic (its `type` and whole payload); null for other types or a payload missing the IDs. */
    fun parse(type: String, payload: JsonObject): DropEvent? = runCatching {
        val data = payload["data"] as? JsonObject ?: return null
        val dropId = data.text("drop_id") ?: return null
        val channelId = data.text("channel_id")
        when (type) {
            "drop-progress" -> DropEvent.Progress(
                dropId, channelId,
                currentMinutes = data.number("current_progress_min") ?: return null,
                requiredMinutes = data.number("required_progress_min") ?: 0,
            )
            "drop-claim" -> DropEvent.Claimable(dropId, channelId, data.text("drop_instance_id") ?: return null)
            else -> null
        }
    }.getOrNull()

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.number(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }?.toInt()
}

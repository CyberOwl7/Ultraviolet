package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** How spending Bits went (a cheer, a Bits power-up). */
sealed interface BitsResult {
    /** Twitch took it; [balance] is the viewer's Bits left when it said. */
    data class Sent(val balance: Long?) : BitsResult
    /** Twitch wants a Client-Integrity token the app couldn't get: use Twitch's page instead. */
    data object IntegrityRequired : BitsResult
    /** Twitch said no, with its reason ([code], e.g. INSUFFICIENT_BALANCE, CHANNEL_NOT_ELIGIBLE, AUTOMOD). */
    data class Refused(val code: String) : BitsResult
    data class Failed(val reason: String) : BitsResult
}

/**
 * Spending Bits from the app, with the website's own mutations: cheering (`sendCheer`, the web chat box's mutation)
 * and Gigantify an emote (`sendGigantifiedChatEmote`). Shapes from open-source Twitch clients, not checked live; buying
 * Bits and subscriptions stays on Twitch's own checkout pages (no API takes payments). Pure parts, for tests.
 */
object BitsSpend {
    /** The smallest cheer Twitch takes. */
    const val MIN_CHEER = 1

    /** A cheer's chat text: Twitch reads the amount from the cheermote in it ("Cheer100 gg"). */
    fun cheerContent(bits: Int, message: String): String = ("Cheer$bits " + message.trim()).trim()

    /** A Gigantify message: Twitch enlarges the emote at its end ("hype Kappa"). */
    fun gigantifyContent(message: String, emoteToken: String): String = (message.trim() + " " + emoteToken).trim()

    /** `sendCheer`'s answer: no validation error is success, with the balance Twitch gives back. */
    fun parseCheer(data: JsonObject): BitsResult {
        val payload = data["sendCheer"] as? JsonObject ?: return BitsResult.Failed("No answer from Twitch")
        val code = payload.obj("validationError")?.str("code")
        return when {
            code != null -> if (ViewerGql.isIntegrity(code)) BitsResult.IntegrityRequired else BitsResult.Refused(code)
            else -> BitsResult.Sent(payload.obj("currentUser")?.balance())
        }
    }

    /** `sendGigantifiedChatEmote`'s answer: no error is success (Twitch says no balance here). */
    fun parseGigantify(data: JsonObject): BitsResult {
        val payload = data["sendGigantifiedChatEmote"] as? JsonObject ?: return BitsResult.Failed("No answer from Twitch")
        val code = payload.obj("error")?.str("code")
        return when {
            code == null || code == "TRANSACTION_ALREADY_COMMITTED" -> BitsResult.Sent(null)
            ViewerGql.isIntegrity(code) -> BitsResult.IntegrityRequired
            else -> BitsResult.Refused(code)
        }
    }

    private fun JsonObject.balance(): Long? = get("bitsBalance")?.takeUnless { it is JsonNull }?.jsonPrimitive?.longOrNull

    internal val CHEER_MUTATION = """
        mutation ChatInput_SendCheer(${'$'}input: SendCheerInput!) {
          sendCheer(input: ${'$'}input) { id currentUser { id bitsBalance } validationError { code } }
        }
    """.trimIndent()

    internal val GIGANTIFY_MUTATION = """
        mutation SendGigantifiedChatEmote(${'$'}input: SendGigantifiedChatEmoteInput!) {
          sendGigantifiedChatEmote(input: ${'$'}input) { error { code } }
        }
    """.trimIndent()
}

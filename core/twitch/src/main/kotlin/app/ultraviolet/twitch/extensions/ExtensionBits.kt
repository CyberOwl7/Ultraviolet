package app.ultraviolet.twitch.extensions

import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject

/** An extension wants [bits] Bits for something: nothing is spent before [transactionId] is confirmed. */
data class BitsOffer(val transactionId: String, val bits: Long, val balance: Long?)

/**
 * What an extension can have changed on the account, with the website's own requests: Bits spent in it
 * (`beginUseBitsInExtension`, which only asks for the price, then `endUseBitsInExtension`) and telling it who the viewer is
 * (`extensionLinkUser`). The requests are in ViewerGql, which has the login. Not tried with a login.
 */
object ExtensionBits {
    internal val BEGIN_MUTATION = """
        mutation BeginUseBits(${'$'}input: BeginUseBitsInExtensionInput!) {
          beginUseBitsInExtension(input: ${'$'}input) { balance bitsRequired transactionID }
        }
    """.trimIndent()

    internal val END_MUTATION = """
        mutation EndUseBits(${'$'}input: EndUseBitsInExtensionInput!) {
          endUseBitsInExtension(input: ${'$'}input) { balance }
        }
    """.trimIndent()

    internal val LINK_MUTATION = """
        mutation LinkUser(${'$'}input: ExtensionLinkUserInput!) {
          extensionLinkUser(input: ${'$'}input) { token { jwt } helixToken { jwt } }
        }
    """.trimIndent()

    fun parseOffer(data: JsonObject): BitsOffer? = data.obj("beginUseBitsInExtension")?.let { o ->
        BitsOffer(o.str("transactionID") ?: return null, o.long("bitsRequired")?.takeIf { it > 0 } ?: return null, o.long("balance"))
    }

    /** The new tokens (token, Helix token), or null. */
    fun parseLink(data: JsonObject): Pair<String, String>? = data.obj("extensionLinkUser")?.let { l ->
        (l.obj("token")?.str("jwt") ?: return null) to (l.obj("helixToken")?.str("jwt") ?: return null)
    }
}

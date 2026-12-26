package app.ultraviolet.twitch.extensions

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.arr
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What an extension (or Twitch's frame around it) asks of the app. */
sealed interface ExtensionAsk {
    /** Twitch's frame is there: it waits for [ExtensionHost.start]. */
    data object FrameReady : ExtensionAsk
    /** The extension's own scripts run: they wait for [ExtensionHost.bootstrap]. */
    data object Loaded : ExtensionAsk
    data class Listen(val target: String) : ExtensionAsk
    data class Unlisten(val target: String) : ExtensionAsk
    /** Follow the channel named [login]. */
    data class Follow(val login: String) : ExtensionAsk
    /** Buy the thing [sku] with Bits. */
    data class UseBits(val sku: String) : ExtensionAsk
    /** Tell the extension's maker who the viewer is. */
    data object ShareIdentity : ExtensionAsk
    data object Subscribe : ExtensionAsk
    data object Minimize : ExtensionAsk
}

/**
 * The website's side of the talk with an extension. Its page runs in a frame of Twitch's (the "supervisor", which keeps the
 * extension from Twitch's page and passes messages on), and this writes and reads those messages. The app's own page
 * around the frame only relays them (`assets/extension_host.html`).
 *
 * Shapes as Twitch's website sends them; on 2026-12-26 three real extensions (two made for phones) started up with exactly these.
 */
class ExtensionHost(
    private val extension: ChannelExtension,
    private val channelId: String,
    private val channelLogin: String,
    private val language: String,
    private val locale: String,
    private val dark: Boolean,
) {
    /** `supervisor-init`: which page to load. */
    fun start(): JsonObject = message("supervisor-init") {
        putJsonObject("options") {
            put("extensionURL", pageUrl())
            put("hostOrigin", ORIGIN)
            putJsonObject("iframeAttrs") {
                put("style", "border:0;display:block;width:100%;height:100vh;")
                put("sandbox", SANDBOX)
            }
        }
    }

    /** The extension's page with what Twitch tells it in its address. */
    internal fun pageUrl(): String {
        val values = linkedMapOf(
            // One made for phones counts as a panel, as in Twitch's own app.
            "anchor" to when {
                extension.mobile || extension.place == ChannelExtension.Place.Panel -> "panel"
                extension.place == ChannelExtension.Place.Component -> "component"
                else -> "video_overlay"
            },
            "language" to language, "locale" to locale, "mode" to "viewer", "state" to "released",
            "platform" to if (extension.mobile) "mobile" else "web",
        )
        val query = values.entries.joinToString("&") { (k, v) -> "$k=" + java.net.URLEncoder.encode(v, "UTF-8") }
        return extension.url + (if ('?' in extension.url) "&" else "?") + query
    }

    /** The extension's start, with the tokens [current] has: its page may start again long after it was opened. */
    fun bootstrap(current: ChannelExtension = extension): JsonObject = message("twitch-ext-bootstrap") {
        put("auth", auth(current))
        putJsonObject("features") {
            put("isBitsEnabled", extension.bits)
            put("isChatEnabled", extension.chat)
            put("isSubscriptionStatusAvailable", extension.subscriptionStatus)
            // The app listens for it: extensions' own connection was the old PubSub.
            put("useSharedPubsub", true)
        }
        put("configuration", extension.configuration)
        putJsonObject("viewerInfo") { put("subscriptionStatus", null as String?) }
    }

    /** Newer tokens for it (they run out after an hour), or the ones of a viewer who told it who they are. */
    fun newAuth(renewed: ChannelExtension): JsonObject = message("twitch-ext-auth") { put("auth", auth(renewed)) }

    private fun auth(x: ChannelExtension): JsonObject = buildJsonObject {
        put("channelId", channelId.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(channelId))
        put("clientId", x.clientId)
        put("helixToken", x.helixToken)
        put("token", x.token)
        put("userId", x.opaqueUserId)
    }

    /** What is going on around it. Sizes in CSS pixels. */
    fun context(game: String?, playing: Boolean, muted: Boolean, width: Int, height: Int): JsonObject = message("twitch-ext-context") {
        val context = buildJsonObject {
            put("language", language)
            put("theme", if (dark) "dark" else "light")
            put("game", game.orEmpty())
            put("playbackMode", "video")
            put("mode", "viewer")
            put("playerChannel", channelLogin)
            put("isFullScreen", false)
            put("isTheatreMode", false)
            put("isPaused", !playing)
            put("isMuted", muted)
            put("displayResolution", "${width}x$height")
        }
        put("context", context)
        put("updatedFields", JsonArray(context.keys.map(::JsonPrimitive)))
    }

    fun visible(on: Boolean): JsonObject = message("twitch-ext-visibility-changed") { put("isVisible", on) }

    fun products(list: List<ExtensionProduct>): JsonObject = message("twitch-ext-bits-products") {
        putJsonArray("products") {
            list.forEach { p ->
                addJsonObject {
                    product(p)
                }
            }
        }
    }

    private fun JsonObjectBuilder.product(p: ExtensionProduct) {
        put("sku", p.sku)
        put("displayName", p.name)
        putJsonObject("cost") {
            put("amount", p.bits)
            put("type", "bits")
        }
    }

    /** The live topic behind [target], or null for one that isn't the extension's to listen to. */
    fun topic(target: String): String? =
        if (!TARGET.matches(target)) null else "channel-ext-v1.${if (target == "global") "all" else channelId}-${extension.clientId}-$target"

    /** A message on a topic ([payload] as Twitch sent it) for the extension that listens to [target]. */
    fun heard(target: String, payload: JsonObject): JsonObject = message("twitch-ext-pubsub-message") {
        putJsonObject("payload") {
            put("target", target)
            put("contentType", payload.str("content_type") ?: "application/json")
            put("content", JsonArray(payload.arr("content").ifEmpty { listOfNotNull(payload["content"] as? JsonPrimitive) }))
        }
    }

    fun cannotListen(target: String, why: String): JsonObject = message("twitch-ext-pubsub-bind-failure") {
        putJsonObject("payload") {
            put("target", target)
            put("error", why)
        }
    }

    fun followed(login: String, did: Boolean): JsonObject = message("twitch-ext-follow-complete") {
        put("channel", login)
        put("didFollow", did)
    }

    /** The answer to [ExtensionAsk.UseBits]: whether the viewer agreed and whether the Bits went. */
    fun bitsUsed(agreed: Boolean, used: Boolean, balance: Long?): JsonObject = message("twitch-ext-use-bits-complete") {
        put("didConfirm", agreed)
        put("didUseBits", used)
        if (balance != null) put("bitsBalance", balance)
    }

    /** The topics that tell of things bought with Bits: everyone's, and with their receipt the viewer's own ([userId]). */
    fun purchases(userId: String?): Pair<String, String?> = "bits-ext-v1-transaction.$channelId-${extension.clientId}" to
        userId?.let { "bits-ext-v1-user-transaction.$it.$channelId-${extension.clientId}" }

    /** Somebody bought something ([payload] as Twitch sent it). */
    fun purchased(payload: JsonObject, products: List<ExtensionProduct>, userId: String?): JsonObject = message("twitch-ext-bits-transaction-complete") {
        val sku = payload.str("sku").orEmpty()
        val buyer = payload.str("user_id")
        putJsonObject("product") { product(products.firstOrNull { it.sku == sku } ?: ExtensionProduct(sku, sku, 0)) }
        put("transactionId", payload.str("transaction_id"))
        put("userId", buyer)
        put("displayName", payload.str("display_name"))
        put("transactionReceipt", payload["transactionReceipt"] ?: JsonPrimitive(null as String?))
        put("initiator", if (buyer != null && buyer == userId) "current_user" else "other")
    }

    companion object {
        /** The page around the frame passes for the website's: Twitch's frame shows in no other. Nothing is loaded from there. */
        const val ORIGIN = "https://www.twitch.tv"
        const val SUPERVISOR = "https://supervisor.ext-twitch.tv"
        const val SANDBOX = "allow-forms allow-scripts allow-same-origin allow-popups allow-popups-to-escape-sandbox"

        /** "broadcast", "global" or "whisper-<opaque ID>": a dot would name another topic of Twitch's. */
        private val TARGET = Regex("[A-Za-z0-9_-]{1,120}")
        private val LOGIN = Regex("[A-Za-z0-9_]{1,40}")

        private fun message(action: String, fields: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
            put("action", action)
            fields()
        }

        /** The message [json] from the frame; null for what the app has no use for (statistics, mostly). */
        fun read(json: String): ExtensionAsk? {
            val m: JsonObject = runCatching { TwitchJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
            fun target(): String? = m.str("target")?.takeIf { TARGET.matches(it) }
            return when (m.str("action")) {
                "supervisor-ready" -> ExtensionAsk.FrameReady
                "twitch-ext-loaded" -> ExtensionAsk.Loaded
                "twitch-ext-pubsub-listen" -> target()?.let(ExtensionAsk::Listen)
                "twitch-ext-pubsub-unlisten" -> target()?.let(ExtensionAsk::Unlisten)
                "twitch-ext-follow-action" -> m.obj("payload")?.str("channel")?.takeIf { LOGIN.matches(it) }?.let { ExtensionAsk.Follow(it.lowercase()) }
                "twitch-ext-use-bits" -> m.str("sku")?.takeIf { it.length in 1..255 }?.let(ExtensionAsk::UseBits)
                "twitch-ext-id-share-request" -> ExtensionAsk.ShareIdentity
                "twitch-ext-subscribe-to-channel" -> ExtensionAsk.Subscribe
                "twitch-ext-minimize" -> ExtensionAsk.Minimize
                else -> null
            }
        }
    }
}

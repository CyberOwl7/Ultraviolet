package app.ultraviolet.twitch.extensions

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.parsing
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.Base64

/**
 * An extension the streamer switched on: a small web page by someone else that Twitch shows beside or over the stream.
 * [token] and [helixToken] are what Twitch gives it to know the channel and, by a made-up ID, the viewer.
 */
data class ChannelExtension(
    val clientId: String,
    val version: String,
    val name: String,
    val summary: String,
    val author: String,
    val iconUrl: String?,
    val place: Place,
    /** Its page; [mobile] when it is the one made for phones. */
    val url: String,
    val mobile: Boolean,
    /** Height of its panel on Twitch's website (CSS pixels), or null. */
    val height: Int? = null,
    val bits: Boolean = false,
    val chat: Boolean = false,
    val subscriptionStatus: Boolean = false,
    /** It can ask who the viewer is. */
    val asksIdentity: Boolean = false,
    val token: String,
    val helixToken: String,
    /** What the streamer and the extension's maker set up for it, passed on as it is. */
    val configuration: JsonObject = JsonObject(emptyMap()),
) {
    enum class Place { Panel, Component, Overlay }

    /** The viewer's ID inside this extension, from [token]; empty when it can't be read. */
    val opaqueUserId: String get() = claims(token)?.str("opaque_user_id").orEmpty()

    /** Whether the viewer has told it who they are. */
    val linked: Boolean get() = claims(token)?.str("user_id")?.isNotBlank() == true

    /** When [token] runs out (epoch ms), or null. */
    val expiresAtMillis: Long? get() = claims(token)?.long("exp")?.let { it * 1000 }

    override fun toString() = "ChannelExtension($clientId $version $place)" // no tokens in logs

    companion object {
        /** What a token says; it isn't checked, Twitch does that. */
        internal fun claims(jwt: String): JsonObject? = runCatching {
            TwitchJson.parseToJsonElement(String(Base64.getUrlDecoder().decode(jwt.split('.')[1]))) as? JsonObject
        }.getOrNull()
    }
}

/** Something an extension sells for Bits. */
data class ExtensionProduct(val sku: String, val name: String, val bits: Long)

/**
 * The extensions of a channel, from Twitch's website API. Not an official one; tried signed out on 2026-12-26 with channels
 * that have some.
 */
class ExtensionsGql(
    private val http: OkHttpClient,
    /** The twitch.tv login's token: with it an extension knows the viewer again next time. */
    private val webToken: () -> String?,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    /** What viewers of [channelId] can open. */
    suspend fun installed(channelId: String): List<ChannelExtension> = parsingData(LIST, { put("id", channelId) }, ::parse)

    /** What [extension] sells. */
    suspend fun products(extension: ChannelExtension): List<ExtensionProduct> =
        parsingData(PRODUCTS, { put("id", extension.clientId); put("version", extension.version) }, ::parseProducts)

    private suspend fun <T> parsingData(query: String, variables: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit, read: (JsonObject) -> T): T {
        val body = gqlQuery(query, variables = variables)
        val auth = webToken()
        val text = try {
            http.postGql(gqlUrl, clientId, body, auth)
        } catch (e: TwitchApiException) {
            // A login Twitch no longer takes: extensions work without one too.
            if (auth == null || e.status != 401) throw e
            http.postGql(gqlUrl, clientId, body)
        }
        return parsing { read(gqlData(text)) }
    }

    companion object {
        private val LIST = """
            query ChannelExtensions(${'$'}id: ID!) { channel(id: ${'$'}id) { id selfInstalledExtensions {
              installation {
                id
                activationConfig { anchor state }
                abilities { isChatEnabled isBitsEnabled isSubscriptionStatusAvailable }
                extension {
                  id clientID version name summary authorName isBitsEnabled hasIdentityLinking iconURLs { square100 }
                  views { mobile { viewerURL } panel { viewerURL height } component { viewerURL } videoOverlay { viewerURL } }
                }
              }
              token { jwt } helixToken { jwt }
              configuration { broadcaster { version content } developer { version content } global { version content } }
            } } }
        """.trimIndent()

        private val PRODUCTS = """
            query ExtensionProducts(${'$'}id: ID!, ${'$'}version: String!) {
              extension(id: ${'$'}id, version: ${'$'}version) { id products { sku displayName cost { amount type } isInDevelopment } }
            }
        """.trimIndent()

        /** [data] of the answer (separate for tests), in the order Twitch shows them: panels, then what is over the video. */
        fun parse(data: JsonObject): List<ChannelExtension> =
            data.obj("channel")?.objects("selfInstalledExtensions").orEmpty().mapNotNull(::extension).distinctBy { it.clientId }.sortedBy { it.place }

        private fun extension(e: JsonObject): ChannelExtension? {
            val installation = e.obj("installation") ?: return null
            val config = installation.obj("activationConfig")
            if (config?.str("state") != "ACTIVE") return null
            val x = installation.obj("extension") ?: return null
            val place = when (config.str("anchor")) {
                "PANEL" -> ChannelExtension.Place.Panel
                "COMPONENT" -> ChannelExtension.Place.Component
                "VIDEO_OVERLAY" -> ChannelExtension.Place.Overlay
                else -> return null // hidden ones have nothing to show
            }
            val views = x.obj("views")
            val own = when (place) {
                ChannelExtension.Place.Panel -> views?.obj("panel")
                ChannelExtension.Place.Component -> views?.obj("component")
                ChannelExtension.Place.Overlay -> views?.obj("videoOverlay")
            }
            val mobile = views?.obj("mobile")?.str("viewerURL")?.let(::pageUrl)
            val abilities = installation.obj("abilities")
            return ChannelExtension(
                clientId = x.str("clientID") ?: return null,
                version = x.str("version") ?: return null,
                name = x.str("name")?.ifBlank { null } ?: return null,
                summary = x.str("summary").orEmpty(),
                author = x.str("authorName").orEmpty(),
                iconUrl = x.obj("iconURLs")?.str("square100")?.takeIf { it.startsWith("https://") },
                place = place,
                url = mobile ?: own?.str("viewerURL")?.let(::pageUrl) ?: return null,
                mobile = mobile != null,
                height = own?.int("height")?.takeIf { it in 100..1000 },
                bits = abilities?.bool("isBitsEnabled") == true && x.bool("isBitsEnabled") == true,
                chat = abilities?.bool("isChatEnabled") == true,
                subscriptionStatus = abilities?.bool("isSubscriptionStatusAvailable") == true,
                asksIdentity = x.bool("hasIdentityLinking") == true,
                token = e.obj("token")?.str("jwt") ?: return null,
                helixToken = e.obj("helixToken")?.str("jwt").orEmpty(),
                configuration = e.obj("configuration")?.let { c -> JsonObject(c.filterValues { it is JsonObject }) } ?: JsonObject(emptyMap()),
            )
        }

        /** Extension pages live on hosts of their own under ext-twitch.tv; one that says otherwise isn't loaded. */
        internal fun pageUrl(url: String): String? = url.takeIf {
            val uri = runCatching { java.net.URI(it) }.getOrNull()
            uri?.scheme == "https" && uri.host?.endsWith(".ext-twitch.tv") == true && uri.userInfo == null && uri.port == -1
        }

        fun parseProducts(data: JsonObject): List<ExtensionProduct> = data.obj("extension")?.objects("products").orEmpty()
            .filter { it.bool("isInDevelopment") != true && it.obj("cost")?.str("type").equals("bits", ignoreCase = true) }
            .mapNotNull { p -> ExtensionProduct(p.str("sku") ?: return@mapNotNull null, p.str("displayName").orEmpty(), p.obj("cost")?.long("amount") ?: return@mapNotNull null) }
    }
}

package app.ultraviolet.twitch

import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.twitch.extensions.ExtensionAsk
import app.ultraviolet.twitch.extensions.ExtensionBits
import app.ultraviolet.twitch.extensions.ExtensionHost
import app.ultraviolet.twitch.extensions.ExtensionProduct
import app.ultraviolet.twitch.extensions.ExtensionsGql
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionsTest {
    private fun json(text: String): JsonObject = TwitchJson.parseToJsonElement(text).jsonObject
    private val list: List<ChannelExtension> by lazy {
        ExtensionsGql.parse(json(javaClass.getResourceAsStream("/events/extensions.json")!!.readBytes().decodeToString())["data"]!!.jsonObject)
    }
    private val places get() = list[0]
    private val host by lazy { ExtensionHost(places, "100", "streamer", "de", "de-DE", dark = true) }

    private operator fun JsonObject.get(vararg path: String) = path.dropLast(1).fold(this) { o, k -> o[k]!!.jsonObject }[path.last()]

    @Test fun `only what is switched on and on Twitch's own hosts`() {
        assertEquals(listOf("geo", "overlay"), list.map { it.clientId }) // panels first
        assertTrue(places.mobile)
        assertTrue(places.url.endsWith("viewer.html"))
        assertEquals(325, places.height)
        assertTrue(places.bits && places.asksIdentity && places.linked)
        assertEquals("U123", places.opaqueUserId)
        assertEquals(1798284316000L, places.expiresAtMillis)
        assertEquals(setOf("broadcaster"), places.configuration.keys)
        assertEquals(ChannelExtension.Place.Overlay, list[1].place)
        assertFalse(list[1].linked || list[1].mobile)
        assertFalse(places.toString().contains("eyJ"))
    }

    @Test fun `page addresses`() {
        assertNull(ExtensionsGql.pageUrl("http://geo.ext-twitch.tv/a"))
        assertNull(ExtensionsGql.pageUrl("https://ext-twitch.tv.example/a"))
        assertNull(ExtensionsGql.pageUrl("https://x@geo.ext-twitch.tv/a"))
        assertNull(ExtensionsGql.pageUrl("https://localhost.rig.twitch.tv:8080/a"))
        assertEquals("https://geo.ext-twitch.tv/geo/1.3.1/a/viewer.html?anchor=panel&language=de&locale=de-DE&mode=viewer&state=released&platform=mobile", host.pageUrl())
        val overlay = ExtensionHost(list[1], "100", "s", "en", "en-US", dark = false).pageUrl()
        assertTrue("anchor=video_overlay" in overlay && "platform=web" in overlay)
    }

    @Test fun `what it is told`() {
        val start = host.start()
        assertEquals("supervisor-init", start["action"]!!.jsonPrimitive.content)
        assertEquals("https://www.twitch.tv", start["options", "hostOrigin"]!!.jsonPrimitive.content)
        val b = host.bootstrap()
        assertEquals("100", b["auth", "channelId"]!!.jsonPrimitive.content)
        assertFalse(b["auth", "channelId"]!!.jsonPrimitive.isString)
        assertEquals("U123", b["auth", "userId"]!!.jsonPrimitive.content)
        assertEquals("true", b["features", "useSharedPubsub"]!!.jsonPrimitive.content)
        val c = host.context("Chess", playing = true, muted = false, width = 320, height = 500)
        assertEquals("dark", c["context", "theme"]!!.jsonPrimitive.content)
        assertEquals("320x500", c["context", "displayResolution"]!!.jsonPrimitive.content)
        assertTrue(c["updatedFields"]!!.jsonArray.any { it.jsonPrimitive.content == "game" })
        val sold = host.purchased(json("""{"sku":"a","transaction_id":"t","user_id":"9","display_name":"N"}"""), listOf(ExtensionProduct("a", "A thing", 50)), "9")
        assertEquals("A thing", sold["product", "displayName"]!!.jsonPrimitive.content)
        assertEquals("current_user", sold["initiator"]!!.jsonPrimitive.content)
    }

    @Test fun `it listens to its own topics only`() {
        assertEquals("channel-ext-v1.100-geo-broadcast", host.topic("broadcast"))
        assertEquals("channel-ext-v1.all-geo-global", host.topic("global"))
        assertEquals("channel-ext-v1.100-geo-whisper-U123", host.topic("whisper-U123"))
        assertNull(host.topic("community-points-user-v1.900"))
        val heard = host.heard("broadcast", json("""{"content_type":"application/json","content":["{\"a\":1}"]}"""))
        assertEquals("{\"a\":1}", heard["payload", "content"]!!.jsonArray.single().jsonPrimitive.content)
    }

    @Test fun `what it asks for`() {
        assertEquals(ExtensionAsk.FrameReady, ExtensionHost.read("""{"action":"supervisor-ready"}"""))
        assertEquals(ExtensionAsk.Loaded, ExtensionHost.read("""{"action":"twitch-ext-loaded"}"""))
        assertEquals(ExtensionAsk.Listen("broadcast"), ExtensionHost.read("""{"action":"twitch-ext-pubsub-listen","target":"broadcast"}"""))
        assertNull(ExtensionHost.read("""{"action":"twitch-ext-pubsub-listen","target":"polls.5"}"""))
        assertEquals(ExtensionAsk.Follow("someone"), ExtensionHost.read("""{"action":"twitch-ext-follow-action","payload":{"channel":"SomeOne"}}"""))
        assertNull(ExtensionHost.read("""{"action":"twitch-ext-follow-action","payload":{"channel":"a/b"}}"""))
        assertEquals(ExtensionAsk.UseBits("x"), ExtensionHost.read("""{"action":"twitch-ext-use-bits","sku":"x"}"""))
        assertEquals(ExtensionAsk.ShareIdentity, ExtensionHost.read("""{"action":"twitch-ext-id-share-request"}"""))
        assertNull(ExtensionHost.read("""{"action":"twitch-ext-network-timing"}"""))
        assertNull(ExtensionHost.read("not json"))
    }

    @Test fun `prices and tokens`() {
        assertEquals(50L, ExtensionBits.parseOffer(json("""{"beginUseBitsInExtension":{"balance":"120","bitsRequired":50,"transactionID":"t"}}"""))!!.bits)
        assertNull(ExtensionBits.parseOffer(json("""{"beginUseBitsInExtension":{"balance":1,"bitsRequired":0,"transactionID":"t"}}""")))
        assertEquals("a" to "b", ExtensionBits.parseLink(json("""{"extensionLinkUser":{"token":{"jwt":"a"},"helixToken":{"jwt":"b"}}}""")))
        val products = ExtensionsGql.parseProducts(
            json("""{"extension":{"products":[{"sku":"a","displayName":"A","cost":{"amount":"50","type":"BITS"},"isInDevelopment":false},{"sku":"b","displayName":"B","cost":{"amount":1,"type":"bits"},"isInDevelopment":true}]}}"""),
        )
        assertEquals(listOf(ExtensionProduct("a", "A", 50)), products)
    }
}

package app.ultraviolet.extensions

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.extensions.BitsOffer
import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.twitch.extensions.ExtensionProduct
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.publicapi.BitsResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class ExtensionSessionTest {
    private fun token(expSeconds: Long, user: String? = null) = "x." +
        Base64.getUrlEncoder().withoutPadding().encodeToString("""{"exp":$expSeconds,"opaque_user_id":"A1"${user?.let { ""","user_id":"$it"""" }.orEmpty()}}""".toByteArray()) + ".x"

    private val extension = ChannelExtension(
        clientId = "geo", version = "1", name = "Places", summary = "", author = "", iconUrl = null, place = ChannelExtension.Place.Panel,
        url = "https://geo.ext-twitch.tv/a.html", mobile = true, bits = true, asksIdentity = true, token = token(3600), helixToken = "h",
    )

    private inner class Fake(override val viewerId: String? = "9") : ExtensionActions {
        val events = MutableSharedFlow<HermesEvent>(extraBufferCapacity = 10)
        val heardWith = mutableListOf<Pair<String, String>>()
        val done = mutableListOf<String>()
        var result: BitsResult = BitsResult.Sent(70)
        override suspend fun renewed(extension: ChannelExtension) = extension.copy(token = token(9999))
        override suspend fun products(extension: ChannelExtension) = listOf(ExtensionProduct("a", "A thing", 50))
        override fun listen(topic: String, extension: ChannelExtension): Flow<HermesEvent> = events.filter { it.topic == topic }.also { heardWith += topic to extension.token }
        override fun ownPurchases(topic: String): Flow<HermesEvent> = events.filter { it.topic == topic }
        override suspend fun follow(login: String) = true.also { done += "follow $login" }
        override suspend fun offer(extension: ChannelExtension, sku: String) = BitsOffer("t-$sku", 50, 120)
        override suspend fun spend(offer: BitsOffer) = result.also { done += "spend ${offer.transactionId}" }
        override suspend fun shareIdentity(extension: ChannelExtension) = (token(9999, "9") to "h2").also { done += "share" }
    }

    private fun TestScope.session(fake: Fake, sent: MutableList<JsonObject>, first: ChannelExtension = extension): ExtensionSession {
        val s = ExtensionSession(first, "100", "streamer", "en", "en-US", dark = true, fake, backgroundScope) { currentTime }
        backgroundScope.launch { s.messages.collect { sent += it } }
        return s
    }

    private val List<JsonObject>.actions get() = map { it.getValue("action").jsonPrimitive.content }
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test fun `starts an extension and brings it its messages`() = runTest(UnconfinedTestDispatcher()) {
        val fake = Fake()
        val sent = mutableListOf<JsonObject>()
        val s = session(fake, sent)
        s.heard("""{"action":"host-ready"}""")
        s.heard("""{"action":"supervisor-ready"}""")
        assertEquals(listOf("supervisor-init"), sent.actions)
        s.heard("""{"action":"twitch-ext-loaded"}""")
        assertEquals(ExtensionSession.Phase.Running, s.phase.value)
        assertEquals(listOf("twitch-ext-bootstrap", "twitch-ext-context", "twitch-ext-visibility-changed", "twitch-ext-bits-products"), sent.actions.drop(1))
        sent.clear()
        s.heard("""{"action":"twitch-ext-pubsub-listen","target":"broadcast"}""")
        s.heard("""{"action":"twitch-ext-pubsub-listen","target":"broadcast"}""")
        val topic = "channel-ext-v1.100-geo-broadcast"
        assertEquals(1, fake.heardWith.count { it.first == topic })
        fake.events.emit(HermesEvent.Message(topic, "", TwitchJson.parseToJsonElement("""{"content":["x"]}""").jsonObject))
        assertEquals(listOf("twitch-ext-pubsub-message"), sent.actions)
        // New tokens before the old ones run out, for the topics too.
        advanceTimeBy(3600_000 - ExtensionSession.RENEW_BEFORE_MS + 1)
        assertEquals("twitch-ext-auth", sent.actions.last())
        assertEquals(token(9999), fake.heardWith.last { it.first == topic }.second)
        s.heard("""{"action":"twitch-ext-pubsub-unlisten","target":"broadcast"}""")
        sent.clear()
        fake.events.emit(HermesEvent.Message(topic, "", JsonObject(emptyMap())))
        assertTrue(sent.isEmpty())
    }

    private fun JsonObject.token() = getValue("auth").jsonObject.text("token")

    @Test fun `an old token is renewed before the start`() = runTest(UnconfinedTestDispatcher()) {
        val sent = mutableListOf<JsonObject>()
        val s = session(Fake(), sent, extension.copy(token = token(0)))
        s.heard("""{"action":"twitch-ext-loaded"}""")
        assertEquals("twitch-ext-bootstrap", sent.first().text("action"))
        assertEquals(token(9999), sent.first().token())
    }

    @Test fun `made anew it starts with the newest token`() = runTest(UnconfinedTestDispatcher()) {
        val sent = mutableListOf<JsonObject>()
        val s = session(Fake(), sent)
        s.heard("""{"action":"twitch-ext-loaded"}""")
        assertEquals(token(3600), sent.first().token())
        advanceTimeBy(3600_000 - ExtensionSession.RENEW_BEFORE_MS + 1)
        sent.clear()
        s.restart()
        s.heard("""{"action":"twitch-ext-loaded"}""")
        assertEquals("twitch-ext-bootstrap", sent.first().text("action"))
        assertEquals(token(9999), sent.first().token())
    }

    @Test fun `Bits only go after a yes, and once`() = runTest(UnconfinedTestDispatcher()) {
        val fake = Fake()
        val sent = mutableListOf<JsonObject>()
        val s = session(fake, sent)
        s.heard("""{"action":"twitch-ext-loaded"}""")
        sent.clear()
        val ask = """{"action":"twitch-ext-use-bits","sku":"a"}"""
        s.heard(ask)
        val q = s.question.value as ExtensionQuestion.UseBits
        assertEquals(50L, q.offer.bits)
        assertTrue(fake.done.isEmpty() && sent.isEmpty())
        // It can't pile up questions meanwhile, nor swap the one that is up.
        s.heard("""{"action":"twitch-ext-follow-action","payload":{"channel":"other"}}""")
        s.heard(ask)
        assertEquals(q, s.question.value)
        assertEquals(listOf("twitch-ext-follow-complete", "twitch-ext-use-bits-complete"), sent.actions)
        sent.clear()
        s.answer(q, true)
        s.answer(q, true)
        assertEquals(listOf("spend t-a"), fake.done)
        assertEquals("true", sent.single().text("didUseBits"))
        // No: nothing goes.
        s.heard(ask)
        s.answer(s.question.value!!, false)
        assertEquals(1, fake.done.size)
        assertEquals("false", sent.last().text("didConfirm"))
        // Something it doesn't sell.
        s.heard("""{"action":"twitch-ext-use-bits","sku":"b"}""")
        assertNull(s.question.value)
        // Refused by Twitch.
        fake.result = BitsResult.Refused("X")
        s.heard(ask)
        s.answer(s.question.value!!, true)
        assertEquals("true" to "false", sent.last().text("didConfirm") to sent.last().text("didUseBits"))
    }

    @Test fun `who the viewer is, only after a yes`() = runTest(UnconfinedTestDispatcher()) {
        val fake = Fake()
        val sent = mutableListOf<JsonObject>()
        val s = session(fake, sent)
        s.heard("""{"action":"twitch-ext-loaded"}""")
        sent.clear()
        s.heard("""{"action":"twitch-ext-id-share-request"}""")
        assertTrue(fake.done.isEmpty() && sent.isEmpty())
        s.answer(s.question.value!!, true)
        assertEquals("twitch-ext-auth", sent.single().text("action"))
        assertTrue(s.extension.linked)
        // It knows now.
        s.heard("""{"action":"twitch-ext-id-share-request"}""")
        assertNull(s.question.value)
    }

    @Test fun `nothing is asked of a guest`() = runTest(UnconfinedTestDispatcher()) {
        val fake = Fake(viewerId = null)
        val sent = mutableListOf<JsonObject>()
        val s = session(fake, sent)
        s.heard("""{"action":"twitch-ext-loaded"}""")
        sent.clear()
        s.heard("""{"action":"twitch-ext-id-share-request"}""")
        s.heard("""{"action":"twitch-ext-use-bits","sku":"a"}""")
        s.heard("""{"action":"twitch-ext-follow-action","payload":{"channel":"other"}}""")
        assertNull(s.question.value)
        assertEquals(listOf("twitch-ext-use-bits-complete", "twitch-ext-follow-complete"), sent.actions)
    }

    @Test fun `the viewer's own purchase is told once, with its receipt`() = runTest(UnconfinedTestDispatcher()) {
        val fake = Fake()
        val sent = mutableListOf<JsonObject>()
        val s = session(fake, sent)
        s.heard("""{"action":"twitch-ext-loaded"}""")
        sent.clear()
        fun bought(user: String) = TwitchJson.parseToJsonElement("""{"data":{"sku":"a","transaction_id":"t","user_id":"$user","display_name":"N","transactionReceipt":"r"}}""").jsonObject
        fake.events.emit(HermesEvent.Message("bits-ext-v1-transaction.100-geo", "", bought("9")))
        fake.events.emit(HermesEvent.Message("bits-ext-v1-user-transaction.9.100-geo", "", bought("9")))
        fake.events.emit(HermesEvent.Message("bits-ext-v1-transaction.100-geo", "", bought("5")))
        assertEquals(listOf("current_user", "other"), sent.map { it.text("initiator") })
    }
}

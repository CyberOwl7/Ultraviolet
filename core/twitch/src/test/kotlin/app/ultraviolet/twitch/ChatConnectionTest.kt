package app.ultraviolet.twitch

import app.cash.turbine.test
import app.ultraviolet.twitch.chat.AnonymousChat
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.IrcChatMapper
import app.ultraviolet.twitch.chat.fillGaps
import app.ultraviolet.twitch.publicapi.ClaimResult
import app.ultraviolet.twitch.publicapi.RedeemResult
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.publicapi.WatchStreakInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ChatConnectionTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = CopyOnWriteArrayList<WebSocket>()

    @After fun tearDown() {
        scope.cancel()
        sockets.forEach { runCatching { it.close(1000, null) } }
        server.close()
    }

    // ---- Gap filling -------------------------------------------------------------------------------------------

    private fun msg(id: String) = ChatEvent.MessageDeleted(id) // any event will do as a marker

    @Test fun `fetches missed chat once the connection is back`() = runTest {
        var fetches = 0
        val events = flowOf(ChatEvent.Connected, msg("a"), ChatEvent.Reconnecting("lost"), ChatEvent.Connected, msg("b"))
            .fillGaps { fetches++; listOf(msg("missed")) }
            .toList()
        assertEquals(1, fetches) // not for the first connect
        val backfill = events.filterIsInstance<ChatEvent.Backfill>().single()
        assertEquals(listOf(msg("missed")), backfill.events)
        assertEquals(6, events.size)
    }

    @Test fun `a failing fetch leaves the chat going`() = runTest {
        flowOf(ChatEvent.Reconnecting("x"), ChatEvent.Connected, msg("b")).fillGaps { error("offline") }.test {
            assertEquals(ChatEvent.Reconnecting("x"), awaitItem())
            assertEquals(ChatEvent.Connected, awaitItem())
            assertEquals(msg("b"), awaitItem())
            awaitComplete()
        }
    }

    @Test fun `chat read again after it was left fills the gap on its first connect`() = runTest {
        val events = flowOf(ChatEvent.Connected, ChatEvent.Connected).fillGaps(resumed = true) { listOf(msg("missed")) }.toList()
        assertEquals(1, events.filterIsInstance<ChatEvent.Backfill>().size)
    }

    // ---- Anonymous chat: one connection for several channels ---------------------------------------------------

    @Test fun `one anonymous connection joins several channels and routes their lines`() = runBlocking {
        val sent = LinkedBlockingQueue<String>()
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sockets += webSocket
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    sent += text
                    if (text.startsWith("NICK")) webSocket.send(":tmi.twitch.tv 001 justinfan1 :Welcome")
                    if (text.startsWith("JOIN")) {
                        text.removePrefix("JOIN ").split(',').forEach { webSocket.send("@room-id=1 :tmi.twitch.tv ROOMSTATE $it") }
                    }
                }
            }).build(),
        )
        server.start()
        val chat = AnonymousChat(OkHttpClient(), server.url("/").toString().replace("http", "ws"), scope = scope)

        val a = scope.async { chat.events("Alpha").filterIsInstance<ChatEvent.Message>().first() }
        val b = scope.async { chat.events("beta").filterIsInstance<ChatEvent.Message>().first() }
        // Both JOINs go over the one socket (in one batch or two).
        val joins = mutableSetOf<String>()
        while (joins.size < 2) {
            val line = sent.poll(10, TimeUnit.SECONDS) ?: error("no JOIN; sent so far: $joins")
            if (line.startsWith("JOIN ")) joins += line.removePrefix("JOIN ").split(',')
        }
        assertEquals(setOf("#alpha", "#beta"), joins)
        assertEquals(1, server.requestCount)
        val socket = sockets.single()
        socket.send("@id=1;user-id=5;room-id=2 :x!x@x.tmi.twitch.tv PRIVMSG #beta :for beta")
        socket.send("@id=2;user-id=5;room-id=1 :x!x@x.tmi.twitch.tv PRIVMSG #alpha :for alpha")
        assertEquals("for alpha", withTimeout(10_000) { a.await() }.message.text)
        assertEquals("for beta", withTimeout(10_000) { b.await() }.message.text)
        // Both flows are done: the channels are left.
        withTimeout(5_000) { while (chat.joined.isNotEmpty()) kotlinx.coroutines.delay(20) }
        assertTrue(chat.joined.isEmpty())
    }

    @Test fun `a channel joined already says connected to a second reader too`() = runBlocking {
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sockets += webSocket
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.startsWith("NICK")) webSocket.send(":tmi.twitch.tv 001 justinfan1 :Welcome")
                    if (text.startsWith("JOIN")) {
                        webSocket.send("@room-id=1 :tmi.twitch.tv ROOMSTATE #delta")
                        webSocket.send("@id=2;first-msg=1;room-id=1 :x!x@x.tmi.twitch.tv PRIVMSG #delta :hi")
                    }
                }
            }).build(),
        )
        server.start()
        val chat = AnonymousChat(OkHttpClient(), server.url("/").toString().replace("http", "ws"), scope = scope)
        // The flags reader alone joins the channel; the chat itself comes later (EventSub refused, say).
        val joined = kotlinx.coroutines.CompletableDeferred<Unit>()
        scope.async { chat.extras("delta").collect { joined.complete(Unit) } }
        withTimeout(10_000) { joined.await() }
        assertEquals(ChatEvent.Connected, withTimeout(5_000) { chat.events("Delta").first() })
    }

    @Test fun `a flags-only reader gets just the first-time and returning chatter flags`() = runBlocking {
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sockets += webSocket
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.startsWith("NICK")) webSocket.send(":tmi.twitch.tv 001 justinfan1 :Welcome")
                    if (text.startsWith("JOIN")) {
                        webSocket.send("@id=1;room-id=1 :x!x@x.tmi.twitch.tv PRIVMSG #gamma :nothing special")
                        webSocket.send("@id=2;first-msg=1;room-id=1 :x!x@x.tmi.twitch.tv PRIVMSG #gamma :hi")
                        webSocket.send("@id=3;returning-chatter=1;room-id=1 :y!y@y.tmi.twitch.tv PRIVMSG #gamma :back")
                    }
                }
            }).build(),
        )
        server.start()
        val chat = AnonymousChat(OkHttpClient(), server.url("/").toString().replace("http", "ws"), scope = scope)

        val flags = withTimeout(10_000) { chat.extras("Gamma").take(2).toList() }
        assertEquals(
            listOf(ChatEvent.MessageFlags("2", firstMessage = true, returningChatter = false), ChatEvent.MessageFlags("3", firstMessage = false, returningChatter = true)),
            flags,
        )
    }

    @Test fun `only lines without anything to flag are passed over`() {
        fun room(line: String) = IrcChatMapper.unflaggedRoom(line)
        assertEquals("gamma", room("@id=1;first-msg=0;returning-chatter=0 :x!x@x.tmi.twitch.tv PRIVMSG #Gamma :first-msg=1 hello"))
        assertEquals("gamma", room(":x!x@x.tmi.twitch.tv PRIVMSG #gamma :no tags"))
        assertNull(room("@id=2;first-msg=1 :x!x@x.tmi.twitch.tv PRIVMSG #gamma :hi"))
        assertNull(room("@id=3;returning-chatter=1;x= :x!x@x.tmi.twitch.tv PRIVMSG #gamma :back"))
        assertNull(room("@ban-duration=5;target-user-id=7 :tmi.twitch.tv CLEARCHAT #gamma :x"))
        assertNull(room("@id=4 :tmi.twitch.tv USERNOTICE #gamma :PRIVMSG #gamma :x"))
        assertNull(room("PING :tmi.twitch.tv"))
        assertNull(room("@id=5"))
    }

    // ---- Channel points (GQL) ----------------------------------------------------------------------------------

    @Test fun `channel points context and integrity refusals`() = runBlocking {
        val data = ViewerGql.parseResponse(
            """{"data":{"community":{"id":"123","channel":{"id":"123","self":{"communityPoints":{"balance":4200,
              "availableClaim":{"id":"claim-1"}}},"communityPointsSettings":{"customRewards":[
              {"id":"r1","title":"Hydrate","cost":500,"backgroundColor":"#00C7AC"}]}}}}}""",
        )
        val points = ViewerGql.parseChannelPoints(data)!!
        assertEquals(4200L, points.balance)
        assertEquals("claim-1", points.claimId)
        assertEquals("Hydrate", points.rewards.getValue("r1").title)
        assertEquals("123", points.channelId)

        val none = ViewerGql.parseChannelPoints(
            ViewerGql.parseResponse("""{"data":{"community":{"channel":{"id":"9","self":{"communityPoints":{"balance":1,"availableClaim":null}}}}}}"""),
        )!!
        assertNull(none.claimId)

        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"failed integrity check"}],"data":{"claimCommunityPoints":null}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"claimCommunityPoints":{"claim":{"id":"claim-1"},"error":null}}}""").build())
        server.start()
        val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
        assertEquals(ClaimResult.IntegrityRequired, gql.claim("123", "claim-1"))
        assertEquals(ClaimResult.Claimed, gql.claim("123", "claim-1"))
        val request = server.takeRequest()
        assertEquals("OAuth tok", request.headers["Authorization"])
        val body = kotlinx.serialization.json.Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("\"ClaimCommunityPoints\"", body["operationName"].toString())
        assertNull(ViewerGql(OkHttpClient(), webToken = { null }).channelPoints("x"))
    }

    @Test fun `reward details and redeeming`() = runBlocking {
        // A reward as the website's ChannelPointsContext returned it (2026-11-26, trimmed).
        val data = ViewerGql.parseResponse(
            """{"data":{"community":{"id":"7","channel":{"id":"7","self":{"communityPoints":{"balance":900,"availableClaim":null}},
              "communityPointsSettings":{"customRewards":[
              {"id":"r1","backgroundColor":"#FFA8A8","cooldownExpiresAt":"2026-11-26T10:00:00Z","cost":500,
               "defaultImage":{"url":"https://x/default-1.png","url2x":"https://x/default-2.png"},"image":null,
               "isEnabled":true,"isInStock":true,"isPaused":false,"isSubOnly":false,"isUserInputRequired":true,
               "prompt":"Say hi","title":"Hi"},
              {"id":"r2","cost":100,"title":"Off","isEnabled":false,"prompt":null}]}}}}}""",
        )
        val rewards = ViewerGql.parseChannelPoints(data)!!.rewards
        val hi = rewards.getValue("r1")
        assertEquals("Say hi", hi.prompt)
        assertEquals("https://x/default-2.png", hi.imageUrl)
        assertTrue(hi.inputRequired)
        assertEquals(java.time.Instant.parse("2026-11-26T10:00:00Z").toEpochMilli(), hi.cooldownEndsAtMs)
        assertEquals(false, hi.available(hi.cooldownEndsAtMs!! - 1))
        assertTrue(hi.available(hi.cooldownEndsAtMs!!))
        assertEquals(false, rewards.getValue("r2").available(0))
        assertNull(rewards.getValue("r2").prompt)

        server.enqueue(MockResponse.Builder().body("""{"data":{"redeemCommunityPointsCustomReward":{"error":null,"redemption":{"id":"x"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"redeemCommunityPointsCustomReward":{"error":{"code":"NOT_ENOUGH_POINTS"},"redemption":null}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"failed integrity check"}],"data":{"redeemCommunityPointsCustomReward":null}}""").build())
        server.start()
        val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
        assertEquals(RedeemResult.Redeemed, gql.redeem("7", hi, " hello ", transactionId = "t1"))
        assertEquals(RedeemResult.Refused("NOT_ENOUGH_POINTS"), gql.redeem("7", hi, "hello"))
        assertEquals(RedeemResult.IntegrityRequired, gql.redeem("7", hi, "hello"))
        val input = kotlinx.serialization.json.Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject["variables"]!!.jsonObject["input"]!!.jsonObject
        assertEquals("\"r1\"", input["rewardID"].toString())
        assertEquals("500", input["cost"].toString())
        assertEquals("\"Say hi\"", input["prompt"].toString())
        assertEquals("\"hello\"", input["textInput"].toString())
        assertEquals("\"t1\"", input["transactionID"].toString())
        assertEquals(32, ViewerGql.newTransactionId().length)
        assertTrue(ViewerGql(OkHttpClient(), webToken = { null }).redeem("7", hi, null) is RedeemResult.Failed)
    }

    @Test fun `power-ups are used natively`() = runBlocking {
        val variants = ViewerGql.parseEmoteVariants(
            ViewerGql.parseResponse(
                """{"data":{"community":{"channel":{"communityPointsSettings":{"emoteVariants":[
                  {"isUnlockable":true,"emote":{"id":"11","token":"abcHi"},"modifications":[
                    {"emote":{"id":"11_BW","token":"abcHi_BW"},"modifier":{"id":"MOD_BW"}}]},
                  {"isUnlockable":false,"emote":{"id":"12","token":"abcBye"},"modifications":[]}]}}}}}""",
            ),
        )!!
        assertEquals(listOf("11", "12"), variants.map { it.id })
        assertTrue(variants[0].unlockable)
        assertEquals("MOD_BW", variants[0].modifications.single().modifierId)
        assertNull(ViewerGql.parseEmoteVariants(ViewerGql.parseResponse("""{"data":{"community":{"channel":{"communityPointsSettings":{}}}}}""")))

        fun powerUp(type: String) = app.ultraviolet.twitch.publicapi.ChannelPoints.PowerUp(type = type, cost = 200, color = "")
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"PersistedQueryNotFound"}]}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"sendHighlightedChatMessage":{"error":null}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"unlockChosenSubscriberEmote":{"balance":5,"error":null}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"unlockRandomSubscriberEmote":{"error":null,"emote":{"id":"13","token":"abcYo"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"sendChatMessageThroughSubscriberMode":{"balance":1,"error":{"code":"TRANSACTION_ALREADY_COMMITTED"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"unlockChosenModifiedSubscriberEmote":{"balance":1,"error":{"code":"INSUFFICIENT_POINTS"}}}}""").build())
        server.start()
        val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
        assertEquals(RedeemResult.Redeemed, gql.redeemPowerUp("7", powerUp("SEND_HIGHLIGHTED_MESSAGE"), " hi ", null, transactionId = "t1"))
        assertEquals(RedeemResult.Unlocked("11", null), gql.redeemPowerUp("7", powerUp("CHOSEN_SUB_EMOTE_UNLOCK"), null, "11"))
        assertEquals(RedeemResult.Unlocked("13", "abcYo"), gql.redeemPowerUp("7", powerUp("RANDOM_SUB_EMOTE_UNLOCK"), null, null))
        assertEquals(RedeemResult.Redeemed, gql.redeemPowerUp("7", powerUp("SINGLE_MESSAGE_BYPASS_SUB_MODE"), "hi", null))
        assertEquals(RedeemResult.Refused("INSUFFICIENT_POINTS"), gql.redeemPowerUp("7", powerUp("CHOSEN_MODIFIED_SUB_EMOTE_UNLOCK"), null, "11_BW"))
        assertTrue(gql.redeemPowerUp("7", powerUp("SEND_HIGHLIGHTED_MESSAGE"), " ", null) is RedeemResult.Failed)
        assertTrue(gql.redeemPowerUp("7", powerUp("GIGANTIFY_AN_EMOTE"), null, null) is RedeemResult.Failed)

        fun body() = kotlinx.serialization.json.Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        val persisted = body()
        assertEquals("\"SendHighlightedChatMessage\"", persisted["operationName"].toString())
        val written = body()
        assertTrue(written["query"].toString().contains("sendHighlightedChatMessage(input:"))
        val input = written["variables"]!!.jsonObject["input"]!!.jsonObject
        assertEquals("\"hi\"", input["message"].toString())
        assertEquals("200", input["cost"].toString())
        assertEquals("\"t1\"", input["transactionID"].toString())
        assertEquals("\"11\"", body()["variables"]!!.jsonObject["input"]!!.jsonObject["emoteID"].toString())
    }

    @Test
    fun `a bonus claim refused for integrity is claimed again with a grabbed token`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"data":{"claimCommunityPoints":{"error":{"code":"INTEGRITY_CHECK_FAILED"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"claimCommunityPoints":{"error":null}}}""").build())
        server.start()
        val grab = FakeIntegrityGrab(null, integrityToken("grabbed"))
        val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString(), integrityGrab = grab)
        assertEquals(ClaimResult.Claimed, gql.claim("7", "c1"))
        assertEquals(listOf<Pair<String?, Boolean>>(null to true), grab.grabs)
        assertNull(server.takeRequest().headers["Client-Integrity"])
        assertEquals("grabbed", server.takeRequest().headers["Client-Integrity"])
    }

    @Test fun `reward limits, power-ups, bits and watch streak`() = runBlocking {
        val data = ViewerGql.parseResponse(
            """{"data":{"community":{"id":"7","channel":{"id":"7","self":{"communityPoints":{"balance":900}},
              "communityPointsSettings":{"customRewards":[
              {"id":"cd","cost":50,"title":"Cooldown","globalCooldownSetting":{"isEnabled":true,"globalCooldownSeconds":60},
               "maxPerStreamSetting":{"isEnabled":false,"maxPerStream":0}},
              {"id":"lim","cost":50,"title":"Limited","maxPerUserPerStreamSetting":{"isEnabled":true,"maxPerUserPerStream":2}},
              {"id":"free","cost":50,"title":"Any time","globalCooldownSetting":{"isEnabled":false,"globalCooldownSeconds":0}},
              {"id":"cpu","cost":0,"title":"Hydrate","pricingType":"BITS","bitsCost":250,"isEnabled":true},
              {"id":"flash","cost":0,"title":"Flashbang!","isEnabled":true}],
              "automaticRewards":[
              {"type":"SEND_HIGHLIGHTED_MESSAGE","cost":null,"defaultCost":200,"isEnabled":true,"backgroundColor":null,
               "defaultBackgroundColor":"#755EBC","image":null,"defaultImage":{"url":"https://x/h.png"}},
              {"type":"RANDOM_SUB_EMOTE_UNLOCK","cost":300,"isEnabled":false,"defaultCost":100},
              {"type":"GIGANTIFY_AN_EMOTE","cost":0,"defaultCost":0,"isEnabled":true},
              {"type":"SOMETHING_NEW","cost":null,"defaultCost":0,"isEnabled":true}]}}}}}""",
        )
        val p = ViewerGql.parseChannelPoints(data)!!
        assertEquals(60, p.rewards.getValue("cd").cooldownSeconds)
        assertNull(p.rewards.getValue("cd").maxPerStream)
        assertTrue(p.rewards.getValue("cd").needsLive)
        assertEquals(2, p.rewards.getValue("lim").maxPerUserPerStream)
        assertTrue(p.rewards.getValue("lim").needsLive)
        assertEquals(false, p.rewards.getValue("free").needsLive)
        assertEquals(listOf("SEND_HIGHLIGHTED_MESSAGE", "RANDOM_SUB_EMOTE_UNLOCK", "GIGANTIFY_AN_EMOTE", "SOMETHING_NEW", "CUSTOM:cpu", "CUSTOM:flash"), p.powerUps.map { it.type })
        // A custom reward at 0 points is a power-up, even when nothing in it says Bits; its price is then unknown.
        assertFalse("flash" in p.rewards)
        assertNull(p.powerUps.last().bits)
        // An unset cost is the default one (not 0); the channel's own cost wins over the default.
        assertEquals(200L, p.powerUps[0].cost)
        assertEquals(300L, p.powerUps[1].cost)
        assertEquals(listOf(false, false, true, true, true, true), p.powerUps.map { it.bitsPriced })
        assertNull(p.powerUps[2].bits)
        assertEquals(250L, p.powerUps[4].bits)
        assertEquals("Hydrate", p.powerUps[4].title)
        // A custom power-up (Bits) is not a points reward.
        assertNull(p.rewards["cpu"])
        assertNull(p.watchStreaks) // Twitch didn't say
        fun streaks(settings: String) = ViewerGql.parseChannelPoints(ViewerGql.parseResponse(
            """{"data":{"community":{"id":"7","channel":{"id":"7","communityPointsSettings":$settings}}}}""",
        ))!!.watchStreaks
        assertEquals(true, streaks("""{"isEnabled":true,"earning":{"watchStreakPoints":[{"points":300,"quantity":2},{"points":350,"quantity":3}]}}"""))
        // An empty list or entries without readable points say nothing: unknown, the reminder stays usable.
        assertNull(streaks("""{"isEnabled":true,"earning":{"watchStreakPoints":[]}}"""))
        assertNull(streaks("""{"isEnabled":true,"earning":{"watchStreakPoints":[{"threshold":2,"pointsAmount":300}]}}"""))
        assertEquals(false, streaks("""{"isEnabled":true,"earning":{"watchStreakPoints":[{"points":0,"quantity":2}]}}"""))
        assertEquals(false, streaks("""{"isEnabled":false}"""))
        assertEquals("#755EBC", p.powerUps[0].color)
        assertEquals("https://x/h.png", p.powerUps[0].imageUrl)
        assertEquals(false, p.powerUps[1].enabled)

        assertEquals(1234L, ViewerGql.parseBitsBalance(ViewerGql.parseResponse("""{"data":{"currentUser":{"id":"1","bitsBalance":1234}}}""")))
        assertNull(ViewerGql.parseBitsBalance(ViewerGql.parseResponse("""{"data":{"currentUser":{"id":"1","bitsBalance":null}}}""")))

        server.enqueue(MockResponse.Builder().body(
            """{"data":{"channel":{"id":"7","self":{"watchStreakMilestone":{"state":"ACTIVE","watchStreakThreshold":3,
              "watchStreakMilestone":{"id":"m","value":"12","shareStatus":"SHAREABLE"}}}}}}""",
        ).build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"channel":{"id":"7","self":{"watchStreakMilestone":null}}}}""").build())
        server.start()
        val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
        assertEquals(WatchStreakInfo(12, "ACTIVE", "m", "SHAREABLE"), gql.watchStreak("7"))
        assertEquals(WatchStreakInfo(0, null), gql.watchStreak("7")) // no streak (none yet, or broken)
        val body = kotlinx.serialization.json.Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("\"RewardList\"", body["operationName"].toString())
        assertEquals("\"7\"", body["variables"]!!.jsonObject["channelID"].toString())
        assertNull(ViewerGql(OkHttpClient(), webToken = { null }).watchStreak("7"))
        assertNull(ViewerGql(OkHttpClient(), webToken = { null }).bitsBalance())
    }

    @Test fun `chat identity is read and changed`() = runBlocking {
        val identity = app.ultraviolet.twitch.publicapi.ChatIdentityGql.parse(
            ViewerGql.parseResponse(
                """{"data":{"currentUser":{"id":"1","login":"me","displayName":"Me","chatColor":"#1e90ff",
                  "selectedBadge":{"setID":"turbo","version":"1","title":"Turbo","imageURL":"https://x/turbo"},
                  "availableBadges":[{"setID":"turbo","version":"1","title":"Turbo","imageURL":"https://x/turbo"},
                    {"setID":"moderator","version":"1","title":"Moderator","imageURL":"https://x/mod"},
                    {"setID":"premium","version":"1","title":"Prime Gaming","imageURL":"https://x/prime"}]},
                  "user":{"id":"9","self":{"selectedBadge":{"setID":"subscriber","version":"3","title":"3-Month Subscriber","imageURL":"https://x/sub"},
                  "availableBadges":[{"setID":"subscriber","version":"3","title":"3-Month Subscriber","imageURL":"https://x/sub"},
                    {"setID":"bits","version":"100","title":"cheer 100","imageURL":"https://x/bits"}]}}}}""",
            ),
        )!!
        assertEquals("#1E90FF", identity.chatColor)
        assertEquals(listOf("turbo/1", "premium/1"), identity.globalBadges.map { it.key })
        assertEquals("turbo", identity.shownBadge?.setId)
        assertEquals("9", identity.channelId)
        assertEquals(listOf("bits/100"), identity.channelBadges.map { it.key })
        assertNull(identity.selectedChannel)
        assertEquals("subscriber/3", identity.subscriberBadge?.key)

        server.enqueue(MockResponse.Builder().body("""{"data":{"selectGlobalBadge":{"user":{"id":"1"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"selectChannelBadge":{"isSuccessful":false,"user":{"id":"1"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"deselectChannelBadge":{"user":{"id":"1"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"updateChatColor":{"user":{"id":"1","chatColor":"#FF0000"}}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"failed integrity check"}],"data":{"deselectGlobalBadge":null}}""").build())
        server.start()
        val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
        val bits = identity.channelBadges.single()
        assertEquals(app.ultraviolet.twitch.publicapi.IdentityResult.Done, gql.selectGlobalBadge(identity.globalBadges[1]))
        assertTrue(gql.selectChannelBadge("9", bits) is app.ultraviolet.twitch.publicapi.IdentityResult.Failed)
        assertEquals(app.ultraviolet.twitch.publicapi.IdentityResult.Done, gql.selectChannelBadge("9", null))
        assertEquals(app.ultraviolet.twitch.publicapi.IdentityResult.Done to "#FF0000", gql.updateChatColor("Red"))
        assertEquals(app.ultraviolet.twitch.publicapi.IdentityResult.IntegrityRequired, gql.selectGlobalBadge(null))

        fun input() = kotlinx.serialization.json.Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject["variables"]!!.jsonObject["input"]!!.jsonObject
        assertEquals("\"premium\"", input()["badgeSetID"].toString())
        val channel = input()
        assertEquals("\"9\"", channel["channelID"].toString())
        assertEquals("\"100\"", channel["badgeSetVersion"].toString())
        assertEquals("\"9\"", input()["channelID"].toString())
        assertEquals("\"Red\"", input()["color"].toString())
    }
}

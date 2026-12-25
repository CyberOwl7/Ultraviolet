package app.ultraviolet.twitch

import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.LiveEventParser
import app.ultraviolet.twitch.live.RewardState
import app.ultraviolet.twitch.live.LiveStateGql
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hermes payloads and the website GraphQL snapshot. Files in `/live/` were captured from the live services on
 * 2026-11-25; the inline JSON for polls, pins and the user points topic follows open-source clients' documentation
 * (nothing of those happened while we listened) and is marked as such.
 */
class LiveEventsTest {
    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/live/$name")?.use { it.readBytes().decodeToString() } ?: error("No fixture $name")

    /** A Hermes notification fixture -> (topic, type, inner payload), the topic made up from the channel ID. */
    private fun notification(name: String, topicPrefix: String, channel: String): LiveEvent? {
        val frame = TwitchJson.parseToJsonElement(fixture(name)).jsonObject
        val inner = TwitchJson.parseToJsonElement(frame["notification"]!!.jsonObject["pubsub"]!!.jsonPrimitive.content).jsonObject
        return LiveEventParser.parse("$topicPrefix.$channel", inner["type"]!!.jsonPrimitive.content, inner)
    }

    private fun parse(topic: String, json: String): LiveEvent? {
        val o = TwitchJson.parseToJsonElement(json).jsonObject
        return LiveEventParser.parse(topic, o["type"]!!.jsonPrimitive.content, o)
    }

    @Test fun `prediction created and resolved, as received`() {
        val created = notification("hermes-prediction-created.json", "predictions-channel-v1", "411377640") as LiveEvent.PredictionChanged
        assertEquals("ACTIVE", created.prediction.status)
        assertEquals("Will Jynxzi Win This?", created.prediction.title)
        assertEquals(listOf("Yes", "No"), created.prediction.outcomes.map { it.title })
        assertEquals(listOf("BLUE", "PINK"), created.prediction.outcomes.map { it.color })
        assertEquals(120, created.prediction.predictionWindow)
        assertTrue(created.prediction.isOpen)

        val resolved = notification("hermes-prediction-resolved.json", "predictions-channel-v1", "93869876") as LiveEvent.PredictionChanged
        assertEquals("RESOLVED", resolved.prediction.status)
        assertEquals("e1b615cc-cebd-4459-a406-a53238e9c8f7", resolved.prediction.winningOutcomeId)
        assertEquals(1_140_170L, resolved.prediction.outcomes.first().channelPoints)
        assertEquals(54, resolved.prediction.outcomes.first().users)
        assertFalse(resolved.prediction.isOpen)
    }

    @Test fun `hype train progress and end, as received`() {
        val progress = (notification("hermes-hype-progression.json", "hype-train-events-v1", "90075649") as LiveEvent.HypeTrainChanged).train
        assertEquals(5, progress.level)
        assertEquals(2_700L, progress.progress)
        assertEquals(3_000L, progress.goal)
        assertEquals(10_500L, progress.total)
        assertEquals(java.time.Instant.parse("2026-11-25T21:52:42.563991993Z").toEpochMilli(), progress.expiresAtMillis)
        assertFalse(progress.ended)

        val end = (notification("hermes-hype-end.json", "hype-train-events-v1", "90075649") as LiveEvent.HypeTrainChanged).train
        assertEquals(progress.id, end.id)
        assertEquals("COMPLETED", end.endReason)
        assertTrue(end.ended)
    }

    @Test fun `a redemption without text, as received`() {
        val r = notification("hermes-reward-redeemed.json", "community-points-channel-v1", "38244180") as LiveEvent.Redeemed
        assertEquals("38244180", r.channelId)
        assertEquals("Imposto.", r.redemption.reward.title)
        assertEquals(50_000L, r.redemption.reward.cost)
        assertEquals("tru3_renegad3", r.redemption.userLogin)
        assertFalse(r.inputRequired)
        assertFalse(r.powerUp)

        // Bits power-ups pay out as rewards for 0 points: never a channel point redemption.
        val gigantify = parse(
            "community-points-channel-v1.7",
            """{"type":"reward-redeemed","data":{"redemption":{"id":"x","channel_id":"7","user":{"id":"1","login":"a"},
               "reward":{"id":"g","reward_type":"GIGANTIFY_AN_EMOTE","title":"","cost":0}}}}""",
        ) as LiveEvent.Redeemed
        assertTrue(gigantify.powerUp)
        val custom = parse(
            "community-points-channel-v1.7",
            """{"type":"reward-redeemed","data":{"redemption":{"id":"y","user":{"id":"1"},
               "reward":{"id":"c","title":"Hydrate","cost":0,"pricing_type":"BITS","bits_cost":100}}}}""",
        ) as LiveEvent.Redeemed
        assertTrue(custom.powerUp)
        val automatic = parse(
            "community-points-channel-v1.7",
            """{"type":"automatic-reward-redeemed","data":{"redemption":{"id":"z","user":{"id":"1"},"reward":{"id":"h","cost":150}}}}""",
        ) as LiveEvent.Redeemed
        assertTrue(automatic.powerUp)
    }

    @Test fun `power-ups say what they are, under Twitch's names for its website`() {
        fun redeemed(type: String, reward: String, more: String = "") = parse(
            "community-points-channel-v1.7",
            """{"type":"$type","data":{"redemption":{"id":"z","user":{"id":"1","login":"a","display_name":"A"},"redeemed_at":"2026-12-23T10:00:00Z",
               "reward":$reward$more}}}""",
        ) as LiveEvent.Redeemed

        val celebration = redeemed(
            "automatic-reward-redeemed",
            """{"id":"c","reward_type":"CELEBRATION","pricing_type":"BITS","cost":0,"bits_cost":0,"default_bits_cost":75}""",
            ""","redemption_metadata":{"celebration_emote_metadata":{"emote":{"id":"25","token":"Kappa"}}}""",
        )
        assertEquals("CELEBRATION", celebration.kind)
        assertEquals(75L, celebration.bits)
        assertEquals("Kappa", celebration.emote)
        assertEquals(0L, celebration.redemption.reward.cost)

        assertEquals("GIGANTIFY_AN_EMOTE", redeemed("automatic-reward-redeemed", """{"id":"g","reward_type":"SEND_GIGANTIFIED_EMOTE","cost":0}""").kind)
        assertEquals("MESSAGE_EFFECT", redeemed("automatic-reward-redeemed", """{"id":"g","reward_type":"SEND_ANIMATED_MESSAGE","cost":0}""").kind)
        val unlock = redeemed("automatic-reward-redeemed", """{"id":"u","reward_type":"RANDOM_SUB_EMOTE_UNLOCK","cost":300}""")
        assertEquals("RANDOM_SUB_EMOTE_UNLOCK", unlock.kind)
        assertEquals(300L, unlock.redemption.reward.cost)
        assertNull(unlock.bits)

        val custom = redeemed("reward-redeemed", """{"id":"h","title":"Hydrate","cost":0,"bits_cost":100,"pricing_type":"BITS"}""")
        assertEquals("CUSTOM", custom.kind)
        assertEquals(100L, custom.bits)
        // Nothing but its price says so: a points reward costs at least 1 point.
        assertEquals("CUSTOM", redeemed("reward-redeemed", """{"id":"h","title":"Hydrate","cost":0}""").kind)
        assertNull(redeemed("reward-redeemed", """{"id":"h","title":"Hydrate","cost":1,"bits_cost":0,"default_bits_cost":0}""").kind)
    }

    @Test fun `points given to a community goal`() {
        val e = parse(
            "community-points-channel-v1.7",
            """{"type":"community-goal-contribution","data":{"timestamp":"2026-12-23T10:00:00Z","contribution":{"channel_id":"7",
               "goal":{"id":"g1","title":"New mic"},"user":{"id":"1","login":"a","display_name":"A"},"amount":500,"total_contribution":1500}}}""",
        ) as LiveEvent.GoalContribution
        assertEquals("New mic", e.redemption.reward.title)
        assertEquals(500L, e.redemption.reward.cost)
        assertEquals("A", e.redemption.userName)
        assertEquals("goal-g1-1-1500", e.redemption.id)
    }

    @Test fun `polls (documented shape)`() {
        // MiniTwitch's PubSub test payload (POLL_CREATE), cut down.
        val created = parse(
            "polls.11148817",
            """{"type":"POLL_UPDATE","data":{"poll":{"poll_id":"3315d0af","owned_by":"11148817","title":"FeelsDankMan",
               "started_at":"2021-11-19T00:00:00.000000000Z","ended_at":null,"duration_seconds":120,"status":"ACTIVE",
               "choices":[{"choice_id":"a","title":"yes","votes":{"total":3,"bits":0,"channel_points":1,"base":2}},
                          {"choice_id":"b","title":"no","votes":{"total":1,"bits":0,"channel_points":0,"base":1}}],
               "votes":{"total":4},"total_voters":4,"remaining_duration_milliseconds":119981}}}""",
        ) as LiveEvent.PollChanged
        assertTrue(created.poll.isActive)
        assertEquals(4, created.poll.totalVotes)
        assertEquals(120, created.poll.duration)
        val done = parse("polls.1", """{"type":"POLL_COMPLETE","data":{"poll":{"poll_id":"p","title":"t","status":"COMPLETED","choices":[]}}}""") as LiveEvent.PollChanged
        assertFalse(done.poll.isActive)
    }

    @Test fun `pins (documented shape)`() {
        // OldTwitch's notes / twitch4j's PinnedChatData: pin-message, update-message, unpin-message.
        val pinned = parse(
            "pinned-chat-updates-v1.42",
            """{"type":"pin-message","data":{"id":"pin-1","pinned_by":{"id":"7","display_name":"AMod"},
               "message":{"id":"msg-1","sender":{"id":"9","display_name":"Viewer","badges":[],"chat_color":"#FF0000"},
               "content":{"text":"read the rules","fragments":[{"text":"read the rules"}]},"type":"MOD",
               "starts_at":1764000000,"updated_at":1764000000,"ends_at":1764000600,"sent_at":1764000000}}}""",
        ) as LiveEvent.Pinned
        assertEquals("pin-1", pinned.pin.id)
        assertEquals("42", pinned.pin.channelId)
        assertEquals("Viewer", pinned.pin.senderName)
        assertEquals("#FF0000", pinned.pin.senderColor)
        assertEquals("read the rules", pinned.pin.text)
        assertEquals("AMod", pinned.pin.pinnedBy)
        assertEquals(1_764_000_600_000L, pinned.pin.endsAtMillis) // seconds and milliseconds are both understood

        val update = parse("pinned-chat-updates-v1.42", """{"type":"update-message","data":{"id":"pin-1","ends_at":1764000900000,"updated_at":1}}""")
        assertEquals(LiveEvent.PinTimingChanged("42", "pin-1", 1_764_000_900_000L), update)
        val forever = parse("pinned-chat-updates-v1.42", """{"type":"update-message","data":{"id":"pin-1","ends_at":0}}""")
        assertEquals(LiveEvent.PinTimingChanged("42", "pin-1", null), forever)
        assertEquals(
            LiveEvent.Unpinned("42", "pin-1"),
            parse("pinned-chat-updates-v1.42", """{"type":"unpin-message","data":{"id":"pin-1","unpinned_by":{"id":"7"},"reason":"UNPIN"}}"""),
        )
    }

    @Test fun `the viewer's own points (documented shape)`() {
        // As lurkloot and TwitchChannelPointsMiner read them.
        val earned = parse(
            "community-points-user-v1.5",
            """{"type":"points-earned","data":{"timestamp":"2026-11-25T10:00:00Z","channel_id":"42",
               "point_gain":{"user_id":"5","channel_id":"42","total_points":50,"reason_code":"CLAIM"},"balance":{"balance":1234}}}""",
        )
        assertEquals(LiveEvent.PointsEarned("5", "42", 50, "CLAIM", 1234), earned)
        val claim = parse("community-points-user-v1.5", """{"type":"claim-available","data":{"claim":{"id":"c-1","channel_id":"42"}}}""")
        assertEquals(LiveEvent.ClaimAvailable("5", "42", "c-1"), claim)
        assertNull(parse("community-points-user-v1.5", """{"type":"claim-available","data":{"claim":{"id":"","channel_id":"42"}}}"""))
    }

    @Test fun `points the viewer spent (documented shape)`() {
        val spent = parse("community-points-user-v1.5", """{"type":"points-spent","data":{"balance":{"user_id":"5","channel_id":"42","balance":734}}}""")
        assertEquals(LiveEvent.PointsSpent("5", "42", 734), spent)
        assertNull(parse("community-points-user-v1.5", """{"type":"points-spent","data":{"balance":{"channel_id":"42"}}}"""))
    }

    @Test fun `reward states from redemptions and updates`() {
        // As received: no cooldown, no limits, in stock.
        val r = notification("hermes-reward-redeemed.json", "community-points-channel-v1", "38244180") as LiveEvent.Redeemed
        assertEquals(
            RewardState("5f64e6a0-352f-4aec-a98b-c092e42b5624", cooldownKnown = true, inStock = true, paused = false, enabled = true, title = "Imposto.", cost = 50_000),
            r.rewardState,
        )
        // Documented shape (twitch4j's ChannelPointsReward): resting, and its limit per stream used up.
        val updated = parse(
            "community-points-channel-v1.7",
            """{"type":"custom-reward-updated","data":{"timestamp":"2026-12-11T10:00:00Z","updated_reward":{"id":"r1","channel_id":"7",
               "is_enabled":true,"is_paused":false,"is_in_stock":true,"max_per_stream":{"is_enabled":true,"max_per_stream":3},
               "global_cooldown":{"is_enabled":true,"global_cooldown_seconds":300},"redemptions_redeemed_current_stream":3,
               "cooldown_expires_at":"2026-12-11T10:05:00Z"}}}""",
        ) as LiveEvent.RewardUpdated
        assertEquals("7", updated.channelId)
        assertEquals(java.time.Instant.parse("2026-12-11T10:05:00Z").toEpochMilli(), updated.state.cooldownEndsAtMs)
        assertEquals(300, updated.state.cooldownSeconds)
        assertEquals(false, updated.state.inStock)
        // The viewer's own redemption on their points topic.
        val mine = parse(
            "community-points-user-v1.5",
            """{"type":"reward-redeemed","data":{"redemption":{"id":"red-1","channel_id":"42","user":{"id":"5"},
               "reward":{"id":"r2","channel_id":"42","title":"Hydrate","cost":100,"is_paused":true}}}}""",
        ) as LiveEvent.Redeemed
        assertEquals("42", mine.channelId)
        assertEquals("red-1", mine.redemption.id)
        assertEquals(RewardState("r2", paused = true, title = "Hydrate", cost = 100), mine.rewardState)
    }

    @Test fun `rewards and community goals that come and go`() {
        fun on(type: String, data: String) = parse("community-points-channel-v1.7", """{"type":"$type","data":$data}""")
        assertEquals(
            LiveEvent.RewardListed("7", true, "r1", "Hydrate", 300),
            on("custom-reward-created", """{"new_reward":{"id":"r1","channel_id":"7","title":"Hydrate","cost":300}}"""),
        )
        assertEquals(
            LiveEvent.RewardListed("7", false, "r1", "Hydrate", 300),
            on("custom-reward-deleted", """{"deleted_reward":{"id":"r1","channel_id":"7","title":"Hydrate","cost":300}}"""),
        )
        assertEquals(
            LiveEvent.CommunityGoalChanged("7", "g1", "updated", "New game", "ENDED", 1000, 1200),
            on("community-goal-updated", """{"community_goal":{"id":"g1","title":"New game","status":"ENDED","goal_amount":1000,"points_contributed":1200}}"""),
        )
        assertNull(on("custom-reward-created", "{}"))
    }

    @Test fun `title and category, creator goals and hype train news`() {
        // No `data` around this one.
        assertEquals(
            LiveEvent.StreamInfoChanged("7", "New title", "Chess", "Old title", "Go"),
            parse(
                "broadcast-settings-update.7",
                """{"channel_id":"7","type":"broadcast_settings_update","channel":"alice","old_status":"Old title","status":"New title",
                   "old_game":"Go","game":"Chess","old_game_id":1,"game_id":2}""",
            ),
        )
        assertEquals(
            LiveEvent.GoalChanged("7", "g", "achieved", "FOLLOWERS", "Almost there", 500, 500),
            parse(
                "creator-goals-events-v1.7",
                """{"type":"goal_achieved","data":{"goal":{"id":"g","contributionType":"FOLLOWERS","state":"ACTIVE","description":"Almost there",
                   "currentContributions":500,"targetContributions":500}}}""",
            ),
        )
        assertEquals(
            LiveEvent.HypeTrainNews("7", LiveEvent.HypeTrainNews.Kind.CONDUCTOR, userName = "Bob", source = "BITS"),
            parse("hype-train-events-v1.7", """{"type":"hype-train-conductor-update","data":{"source":"BITS","user":{"id":"9","login":"bob","display_name":"Bob"}}}"""),
        )
        assertEquals(
            LiveEvent.HypeTrainNews("7", LiveEvent.HypeTrainNews.Kind.READY_AGAIN),
            parse("hype-train-events-v1.7", """{"type":"hype-train-cooldown-expiration"}"""),
        )
        assertNull(parse("broadcast-settings-update.7", """{"type":"broadcast_settings_update"}"""))
    }

    @Test fun `unknown and broken payloads give nothing`() {
        assertNull(parse("polls.1", """{"type":"POLL_UPDATE","data":{"poll":{"title":"no id"}}}"""))
        assertNull(parse("video-playback-by-id.1", """{"type":"viewcount","viewers":5}"""))
        assertNull(parse("community-points-channel-v1.1", """{"type":"custom-reward-updated","data":{}}"""))
        assertNull(LiveEventParser.parse("predictions-channel-v1.1", "event-updated", buildJsonObject { }))
    }

    @Test fun `the snapshot query's answer, as received`() {
        val data = ViewerGql.parseResponse(fixture("gql-live-state-query.json"))
        val s = LiveStateGql.parse("1333550860", data)
        assertNull(s.poll)
        val p = s.prediction!!
        assertEquals("LOCKED", p.status)
        assertEquals(listOf("Buff Enjoyers", "Kastalia"), p.outcomes.map { it.title })
        assertEquals(1_884_694L, p.outcomes[0].channelPoints)
        val pin = s.pin!!
        assertEquals("LotuDev", pin.senderName)
        assertEquals("#FF7F50", pin.senderColor)
        assertEquals("C0RSAKA", pin.pinnedBy)
        assertNull(pin.endsAtMillis)
        assertNull(s.hypeTrain)
    }

    @Test fun `a running hype train in the snapshot, as received`() {
        // The sweep asked several channels in one request (aliases c0/u0, ...); one with a running hype train.
        val all = TwitchJson.parseToJsonElement(fixture("gql-live-state.json")).jsonObject["data"]!!.jsonObject
        val channels = all.filterKeys { it.startsWith("c") }.values.map { it.jsonObject }
        val withTrain = channels.first { (it["hypeTrain"] as? JsonObject)?.get("execution") is JsonObject }
        val s = LiveStateGql.parse(withTrain["id"]!!.jsonPrimitive.content, JsonObject(mapOf("channel" to withTrain)))
        val train = s.hypeTrain!!
        assertEquals(1, train.level)
        assertTrue(train.goal > 0 && train.progress in 0..train.goal)
        assertNotNull(train.expiresAtMillis)
    }
}

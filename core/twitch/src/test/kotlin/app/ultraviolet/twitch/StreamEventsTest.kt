package app.ultraviolet.twitch

import app.ultraviolet.twitch.eventsub.EventSubMessage
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.twitch.stream.StreamEvents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads as in the examples of https://dev.twitch.tv/docs/eventsub/reference. */
class StreamEventsTest {
    private fun frame(type: String, version: String, condition: String, event: String) = """
        {"metadata":{"message_id":"m","message_type":"notification","message_timestamp":"2026-11-23T10:00:00.5Z",
          "subscription_type":"$type","subscription_version":"$version"},
         "payload":{"subscription":{"id":"s","status":"enabled","type":"$type","version":"$version",
            "condition":$condition,"transport":{"method":"websocket","session_id":"s-1"},"created_at":"2026-11-23T09:00:00Z","cost":0},
          "event":$event}}
    """.trimIndent()

    private fun parse(type: String, event: String, condition: String = """{"broadcaster_user_id":"1337"}""", version: String = "1") =
        StreamEvents.parse(EventSubMessage.parse(frame(type, version, condition, event)) as EventSubMessage.Notification)

    private val broadcaster = """"broadcaster_user_id":"1337","broadcaster_user_login":"cool_user","broadcaster_user_name":"Cool_User""""

    @Test
    fun `subscribes to every stream manager event with the right versions and conditions`() {
        val specs = StreamEvents.specs("1337")
        assertEquals("2", specs.single { it.type == "channel.follow" }.version)
        assertEquals(mapOf("broadcaster_user_id" to "1337", "moderator_user_id" to "1337"), specs.single { it.type == "channel.follow" }.condition)
        assertEquals(
            setOf(mapOf("to_broadcaster_user_id" to "1337"), mapOf("from_broadcaster_user_id" to "1337")),
            specs.filter { it.type == "channel.raid" }.map { it.condition }.toSet(),
        )
        assertTrue(specs.filter { it.type != "channel.follow" }.all { it.version == "1" })
    }

    @Test
    fun `poll begin, progress and end`() {
        val event = """{"id":"p1",$broadcaster,"title":"Aren't shoes just really hard socks?",
            "choices":[{"id":"c1","title":"Blue","bits_votes":0,"channel_points_votes":5,"votes":15},{"id":"c2","title":"Yellow","bits_votes":0,"channel_points_votes":0,"votes":7}],
            "bits_voting":{"is_enabled":false,"amount_per_vote":0},"channel_points_voting":{"is_enabled":true,"amount_per_vote":10},
            "started_at":"2026-11-23T10:00:00Z","ends_at":"2026-11-23T10:01:30Z"}"""
        val begin = parse("channel.poll.begin", event) as StreamEvent.PollUpdate
        assertEquals(StreamEvent.Phase.BEGIN, begin.phase)
        assertEquals("ACTIVE", begin.poll.status)
        assertEquals(90, begin.poll.duration)
        assertEquals(22, begin.poll.totalVotes)
        assertEquals(10, begin.poll.channelPointsPerVote)
        assertEquals(StreamEvent.Phase.PROGRESS, (parse("channel.poll.progress", event) as StreamEvent.PollUpdate).phase)

        val ended = event.replace(""""ends_at":"2026-11-23T10:01:30Z"""", """"status":"completed","ended_at":"2026-11-23T10:01:30Z"""")
        val end = parse("channel.poll.end", ended) as StreamEvent.PollUpdate
        assertEquals("COMPLETED", end.poll.status)
        assertEquals("2026-11-23T10:01:30Z", end.poll.endedAt)
    }

    @Test
    fun `prediction lock and end`() {
        val outcomes = """"outcomes":[{"id":"o1","title":"Yes","color":"blue","users":10,"channel_points":15000,
            "top_predictors":[{"user_name":"Cool_User","user_login":"cool_user","user_id":"1234","channel_points_won":null,"channel_points_used":500}]},
            {"id":"o2","title":"No","color":"pink","users":3,"channel_points":2000,"top_predictors":null}]"""
        val lock = parse(
            "channel.prediction.lock",
            """{"id":"pr1",$broadcaster,"title":"Win?",$outcomes,"started_at":"2026-11-23T10:00:00Z","locked_at":"2026-11-23T10:02:00Z"}""",
        ) as StreamEvent.PredictionUpdate
        assertEquals("LOCKED", lock.prediction.status)
        assertEquals("BLUE", lock.prediction.outcomes[0].color)
        assertEquals(15000L, lock.prediction.outcomes[0].channelPoints)

        val begin = parse(
            "channel.prediction.begin",
            """{"id":"pr1",$broadcaster,"title":"Win?",$outcomes,"started_at":"2026-11-23T10:00:00Z","locks_at":"2026-11-23T10:05:00Z"}""",
        ) as StreamEvent.PredictionUpdate
        assertEquals(300, begin.prediction.predictionWindow)
        assertEquals("ACTIVE", begin.prediction.status)

        val end = parse(
            "channel.prediction.end",
            """{"id":"pr1",$broadcaster,"title":"Win?","winning_outcome_id":"o2",$outcomes,"status":"resolved",
               "started_at":"2026-11-23T10:00:00Z","ended_at":"2026-11-23T10:10:00Z"}""",
        ) as StreamEvent.PredictionUpdate
        assertEquals("RESOLVED", end.prediction.status)
        assertEquals("o2", end.prediction.winningOutcomeId)
    }

    @Test
    fun `channel point redemption`() {
        val e = parse(
            "channel.channel_points_custom_reward_redemption.add",
            """{"id":"17fa2df1-ad76-4804-bfa5-a40ef63efe63",$broadcaster,"user_id":"9001","user_login":"cooler_user","user_name":"Cooler_User",
               "user_input":"pogchamp","status":"unfulfilled","reward":{"id":"92af127c","title":"title","cost":100,"prompt":"reward prompt"},
               "redeemed_at":"2026-11-23T10:00:00Z"}""",
        ) as StreamEvent.RedemptionAdded
        assertEquals("UNFULFILLED", e.redemption.status)
        assertEquals("pogchamp", e.redemption.userInput)
        assertEquals("92af127c", e.redemption.reward.id)
        assertEquals(100L, e.redemption.reward.cost)
    }

    @Test
    fun `power-ups and Twitch's own rewards`() {
        val celebration = parse(
            "channel.channel_points_automatic_reward_redemption.add",
            """{"id":"a1",$broadcaster,"user_id":"9001","user_login":"cooler_user","user_name":"Cooler_User",
               "reward":{"type":"celebration","cost":0,"unlocked_emote":null},"message":{"text":"","emotes":null},"user_input":"","redeemed_at":"2026-12-23T10:00:00Z"}""",
        ) as StreamEvent.RedemptionAdded
        assertEquals("CELEBRATION", celebration.kind)
        assertEquals(null, celebration.bits)
        // Nothing to fulfil: not in the streamer's queue.
        assertEquals("FULFILLED", celebration.redemption.status)

        val unlock = parse(
            "channel.channel_points_automatic_reward_redemption.add",
            """{"id":"a2",$broadcaster,"user_id":"9001","user_login":"cooler_user","user_name":"Cooler_User",
               "reward":{"type":"random_sub_emote_unlock","cost":300,"unlocked_emote":{"id":"25","name":"Kappa"}},"redeemed_at":"2026-12-23T10:00:00Z"}""",
        ) as StreamEvent.RedemptionAdded
        assertEquals("Kappa", unlock.emote)
        assertEquals(300L, unlock.redemption.reward.cost)

        val custom = parse(
            "channel.custom_power_up_redemption.add",
            """{"id":"a3",$broadcaster,"user_id":"9001","user_login":"cooler_user","user_name":"Cooler_User","user_input":"now",
               "status":"fulfilled","custom_power_up":{"id":"p1","title":"Hydrate","bits":100,"prompt":""},"redeemed_at":"2026-12-23T10:00:00Z"}""",
        ) as StreamEvent.RedemptionAdded
        assertEquals("CUSTOM", custom.kind)
        assertEquals(100L, custom.bits)
        assertEquals("Hydrate", custom.redemption.reward.title)
        assertEquals("now", custom.redemption.userInput)
    }

    @Test
    fun `ad break`() {
        val e = parse(
            "channel.ad_break.begin",
            """{"duration_seconds":60,"started_at":"2026-11-23T10:00:00Z","is_automatic":true,$broadcaster,
               "requester_user_id":"1337","requester_user_login":"cool_user","requester_user_name":"Cool_User"}""",
        ) as StreamEvent.AdBreakBegan
        assertEquals(60, e.durationSeconds)
        assertTrue(e.isAutomatic)
    }

    @Test
    fun `follows, subs, gifts, cheers`() {
        val follow = parse(
            "channel.follow",
            """{"user_id":"1234","user_login":"cool_user","user_name":"Cool_User",$broadcaster,"followed_at":"2026-11-23T10:00:00Z"}""",
            """{"broadcaster_user_id":"1337","moderator_user_id":"1337"}""",
            version = "2",
        ) as StreamEvent.Followed
        assertEquals("Cool_User", follow.user.name)

        val sub = parse(
            "channel.subscribe",
            """{"user_id":"1234","user_login":"cool_user","user_name":"Cool_User",$broadcaster,"tier":"1000","is_gift":false}""",
        ) as StreamEvent.Subscribed
        assertEquals("1000", sub.tier)

        val resub = parse(
            "channel.subscription.message",
            """{"user_id":"1234","user_login":"cool_user","user_name":"Cool_User",$broadcaster,"tier":"2000",
               "message":{"text":"Love the stream! FevziGG","emotes":[{"begin":23,"end":30,"id":"302976485"}]},
               "cumulative_months":15,"streak_months":null,"duration_months":6}""",
        ) as StreamEvent.Resubscribed
        assertEquals(15, resub.cumulativeMonths)
        assertNull(resub.streakMonths)
        assertEquals("Love the stream! FevziGG", resub.message)

        val anonGift = parse(
            "channel.subscription.gift",
            """{"user_id":null,"user_login":null,"user_name":null,$broadcaster,"total":2,"tier":"1000","cumulative_total":null,"is_anonymous":true}""",
        ) as StreamEvent.GiftedSubs
        assertNull(anonGift.gifter)
        assertEquals(2, anonGift.total)

        val cheer = parse(
            "channel.cheer",
            """{"is_anonymous":false,"user_id":"1234","user_login":"cool_user","user_name":"Cool_User",$broadcaster,"message":"pogchamp","bits":1000}""",
        ) as StreamEvent.Cheered
        assertEquals(1000, cheer.bits)
        assertEquals("cool_user", cheer.user!!.login)
    }

    @Test
    fun `raids in both directions`() {
        val event = """{"from_broadcaster_user_id":"1234","from_broadcaster_user_login":"cool_user","from_broadcaster_user_name":"Cool_User",
            "to_broadcaster_user_id":"1337","to_broadcaster_user_login":"cooler_user","to_broadcaster_user_name":"Cooler_User","viewers":9001}"""
        val incoming = parse("channel.raid", event, """{"from_broadcaster_user_id":"","to_broadcaster_user_id":"1337"}""") as StreamEvent.RaidReceived
        assertEquals("Cool_User", incoming.from.name)
        assertEquals(9001, incoming.viewers)
        val outgoing = parse("channel.raid", event, """{"from_broadcaster_user_id":"1234","to_broadcaster_user_id":""}""") as StreamEvent.RaidSent
        assertEquals("cooler_user", outgoing.to.login)
    }

    @Test
    fun `online and offline, unknown types ignored`() {
        val online = parse(
            "stream.online",
            """{"id":"9001",$broadcaster,"type":"live","started_at":"2026-11-23T10:00:00Z"}""",
        ) as StreamEvent.StreamOnline
        assertEquals("live", online.type)
        assertTrue(parse("stream.offline", """{$broadcaster}""") is StreamEvent.StreamOffline)
        assertNull(parse("channel.update", """{$broadcaster,"title":"x"}"""))
        assertNull("broken payloads are dropped, not thrown", parse("channel.follow", """{"followed_at":"x"}""", version = "2"))
    }
}

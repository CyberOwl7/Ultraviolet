package app.ultraviolet.twitch

import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.eventsub.EventSubMessage
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModEventParser
import app.ultraviolet.twitch.stream.ChannelChange
import app.ultraviolet.twitch.stream.ChannelChanges
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads as in the examples of https://dev.twitch.tv/docs/eventsub/reference. */
class ChannelChangesTest {
    private fun notification(type: String, event: String) =
        EventSubMessage.Notification("m", "2026-12-23T10:00:00Z", type, emptyMap(), Json.parseToJsonElement(event).jsonObject)

    private fun parse(type: String, event: String) = ChannelChanges.parse(notification(type, event))

    @Test fun `moderators get what they may read, the owner everything, each type once`() {
        val own = ChannelChanges.specs("7", "7")
        val moderated = ChannelChanges.specs("7", "5")
        assertEquals(own.size, own.map { it.type }.toSet().size)
        assertTrue(own.map { it.type }.containsAll(moderated.map { it.type }))
        assertTrue(moderated.all { it.condition == mapOf("broadcaster_user_id" to "7", "moderator_user_id" to "5") })
        assertEquals("2", moderated.single { it.type == "channel.follow" }.version)
        assertEquals("2", own.single { it.type == "channel.update" }.version)
        assertFalse(moderated.any { it.type == "channel.subscribe" || it.type == "channel.ad_break.begin" })
        // Asked for at login, but no reason to ask for a new one.
        assertTrue(Scopes.requested.containsAll(Scopes.chatEvents))
        assertTrue(Scopes.chatEvents.none { it in Scopes.all })
        assertTrue(Scopes.requested.containsAll(Scopes.suspicion) && Scopes.suspicion.none { it in Scopes.all })
    }

    @Test fun `the stream's title and category, and a sub that ended`() {
        assertEquals(
            ChannelChange.Info("Best Stream Ever", "Fortnite"),
            parse("channel.update", """{"broadcaster_user_id":"7","title":"Best Stream Ever","language":"en","category_id":"33214","category_name":"Fortnite"}"""),
        )
        assertEquals(
            ChannelChange.SubscriptionEnded("9", "bob", "Bob", true, "2026-12-23T10:00:00Z"),
            parse("channel.subscription.end", """{"user_id":"9","user_login":"bob","user_name":"Bob","broadcaster_user_id":"7","tier":"1000","is_gift":true}"""),
        )
    }

    @Test fun `rewards and redemptions`() {
        val reward = """{"id":"r","title":"Cool Reward","cost":100,"is_enabled":true,"is_paused":true}"""
        assertEquals(ChannelChange.RewardListed(true, "r", "Cool Reward", 100), parse("channel.channel_points_custom_reward.add", reward))
        assertEquals(ChannelChange.RewardListed(false, "r", "Cool Reward", 100), parse("channel.channel_points_custom_reward.remove", reward))
        assertEquals(
            ChannelChange.RewardUpdated("r", "Cool Reward", 100, enabled = true, paused = true),
            parse("channel.channel_points_custom_reward.update", reward),
        )
        fun redemption(status: String) = parse(
            "channel.channel_points_custom_reward_redemption.update",
            """{"id":"x","user_id":"9","user_login":"bob","user_name":"Bob","user_input":"","status":"$status","reward":{"id":"r","title":"Cool Reward","cost":100}}""",
        )
        assertEquals(ChannelChange.RedemptionDone("x", "Bob", "Cool Reward", refunded = false), redemption("fulfilled"))
        assertEquals(ChannelChange.RedemptionDone("x", "Bob", "Cool Reward", refunded = true), redemption("canceled"))
        assertNull(redemption("unfulfilled"))
    }

    @Test fun `charity campaigns and shoutouts received`() {
        assertEquals(
            ChannelChange.Charity("c", true, "Example name", "1500.00 USD"),
            parse(
                "channel.charity_campaign.start",
                """{"id":"c","charity_name":"Example name","current_amount":{"value":0,"decimal_places":2,"currency":"USD"},
                   "target_amount":{"value":150000,"decimal_places":2,"currency":"USD"}}""",
            ),
        )
        assertEquals(
            ChannelChange.ShoutoutReceived("9", "bob", "Bob", 860, "2026-12-23T10:00:00Z"),
            parse(
                "channel.shoutout.receive",
                """{"from_broadcaster_user_id":"9","from_broadcaster_user_login":"bob","from_broadcaster_user_name":"Bob","viewer_count":860}""",
            ),
        )
        assertNull(parse("channel.shoutout.receive", "{}"))
        assertNull(parse("channel.follow", "{}"))
    }

    @Test fun `moderation only chat shows`() {
        fun mod(type: String, event: String) = notification(type, event).let { ModEventParser.parse(it.subscriptionType, it.event, it.timestamp) }
        val suspicion = mod(
            "channel.suspicious_user.update",
            """{"broadcaster_user_id":"7","moderator_user_id":"5","moderator_user_name":"Mia","moderator_user_login":"mia","user_id":"9",
               "user_name":"Bob","user_login":"bob","low_trust_status":"restricted"}""",
        ) as ModEvent.SuspicionChanged
        assertEquals("restricted" to "Mia", suspicion.lowTrustStatus to suspicion.moderator!!.display)
        val read = mod("channel.warning.acknowledge", """{"broadcaster_user_id":"7","user_id":"9","user_login":"bob","user_name":"Bob"}""")
        assertEquals("Bob", (read as ModEvent.WarningAcknowledged).user.display)
        val settings = mod("automod.settings.update", """{"broadcaster_user_id":"7","moderator_user_id":"5","moderator_user_name":"Mia","moderator_user_login":"mia","overall_level":null}""")
        assertNull((settings as ModEvent.AutoModSettingsChanged).level)
    }
}

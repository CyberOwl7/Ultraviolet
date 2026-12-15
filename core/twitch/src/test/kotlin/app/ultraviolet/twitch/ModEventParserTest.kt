package app.ultraviolet.twitch

import app.ultraviolet.twitch.eventsub.EventSubMessage
import app.ultraviolet.twitch.helix.ChatSettings
import app.ultraviolet.twitch.moderation.Lockdown
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModEventParser
import app.ultraviolet.twitch.moderation.ModTypes
import app.ultraviolet.twitch.moderation.after
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads are the examples from Twitch's EventSub reference (channel-moderation and automod pages). */
class ModEventParserTest {
    private fun parse(type: String, event: String) =
        ModEventParser.parse(type, Json.parseToJsonElement(event).jsonObject, "2026-11-23T10:00:00Z")

    @Test
    fun `channel moderate v2 warn`() {
        val e = parse(ModTypes.MODERATE, """{
          "broadcaster_user_id": "423374343", "broadcaster_user_login": "glowillig", "broadcaster_user_name": "glowillig",
          "source_broadcaster_user_id": "41292030", "source_broadcaster_user_login": "adflynn404", "source_broadcaster_user_name": "adflynn404",
          "moderator_user_id": "424596340", "moderator_user_login": "quotrok", "moderator_user_name": "quotrok",
          "action": "warn", "followers": null, "slow": null, "vip": null, "unvip": null,
          "warn": {"user_id": "141981764", "user_login": "twitchdev", "user_name": "TwitchDev", "reason": "cut it out", "chat_rules_cited": null},
          "unmod": null, "ban": null, "unban": null, "timeout": null, "untimeout": null, "raid": null, "unraid": null,
          "delete": null, "automod_terms": null, "unban_request": null, "shared_chat_ban": null, "shared_chat_unban": null,
          "shared_chat_timeout": null, "shared_chat_untimeout": null, "shared_chat_delete": null}""") as ModEvent.Action
        assertEquals("warn", e.action)
        assertEquals("423374343", e.channelId)
        assertEquals("quotrok", e.moderator.login)
        assertEquals("TwitchDev", e.target?.display)
        assertEquals("cut it out", e.reason)
        assertEquals("adflynn404", e.sourceChannelLogin)
    }

    @Test
    fun `channel moderate timeout, delete and slow`() {
        val base = """"broadcaster_user_id":"1","broadcaster_user_login":"c","broadcaster_user_name":"C",
            "source_broadcaster_user_id":"1","source_broadcaster_user_login":"c","source_broadcaster_user_name":null,
            "moderator_user_id":"2","moderator_user_login":"m","moderator_user_name":"M","""
        val timeout = parse(ModTypes.MODERATE, """{$base "action":"timeout",
            "timeout":{"user_id":"3","user_login":"u","user_name":"U","reason":null,"expires_at":"2026-11-23T10:10:00Z"}}""") as ModEvent.Action
        assertEquals("3", timeout.target?.id)
        assertEquals("2026-11-23T10:10:00Z", timeout.expiresAt)
        assertNull(timeout.reason)
        assertNull(timeout.sourceChannelLogin)

        val delete = parse(ModTypes.MODERATE, """{$base "action":"delete",
            "delete":{"user_id":"3","user_login":"u","user_name":"U","message_id":"msg-1","message_body":"buy followers"}}""") as ModEvent.Action
        assertEquals("msg-1", delete.messageId)
        assertEquals("buy followers", delete.messageText)

        val slow = parse(ModTypes.MODERATE, """{$base "action":"slow","slow":{"wait_time_seconds":30}}""") as ModEvent.Action
        assertEquals(30, slow.slowSeconds)
        assertNull(slow.target)

        val terms = parse(ModTypes.MODERATE, """{$base "action":"add_blocked_term",
            "automod_terms":{"action":"add","list":"blocked","terms":["bad","worse"],"from_automod":false}}""") as ModEvent.Action
        assertEquals(listOf("bad", "worse"), terms.terms)

        val unbanRequest = parse(ModTypes.MODERATE, """{$base "action":"deny_unban_request",
            "unban_request":{"is_approved":false,"user_id":"3","user_login":"u","user_name":"U","moderator_message":"no"}}""") as ModEvent.Action
        assertEquals("u", unbanRequest.target?.login)
        assertEquals("no", unbanRequest.moderatorMessage)

        val shared = parse(ModTypes.MODERATE, """{$base "action":"shared_chat_ban",
            "shared_chat_ban":{"user_id":"3","user_login":"u","user_name":"U","reason":"spam"}}""") as ModEvent.Action
        assertEquals("spam", shared.reason)
        assertEquals("3", shared.target?.id)
    }

    @Test
    fun `automod hold and update v2`() {
        val held = parse(ModTypes.AUTOMOD_HOLD, """{
           "broadcaster_user_id": "1337", "broadcaster_user_login": "blah", "broadcaster_user_name": "blahblah",
           "user_id": "4242", "user_login": "baduser", "user_name": "badbaduser", "message_id": "bad-message-id",
           "message": {"text": "This is a bad message… pogchamp", "fragments": [
               {"type": "text", "text": "This is a bad message… ", "cheermote": null, "emote": null},
               {"type": "cheermote", "text": "pogchamp", "cheermote": {"prefix": "pogchamp", "bits": 1000, "tier": 1}, "emote": null}]},
           "reason": "automod", "automod": {"category": "aggressive", "level": 1,
             "boundaries": [{"start_pos": 0, "end_pos": 10}, {"start_pos": 20, "end_pos": 30}]},
           "blocked_term": null, "held_at": "2022-12-02T15:00:00.00Z"}""") as ModEvent.AutoModHeld
        assertEquals("bad-message-id", held.messageId)
        assertEquals("badbaduser", held.user.display)
        assertEquals("aggressive", held.category)
        assertEquals(1, held.level)
        assertEquals("This is a bad message… pogchamp", held.text)

        val update = parse(ModTypes.AUTOMOD_UPDATE, """{
           "broadcaster_user_id": "1337", "broadcaster_user_login": "blah", "broadcaster_user_name": "blahblah",
           "moderator_user_id": "9001", "moderator_user_login": "the_mod", "moderator_user_name": "The_Mod",
           "user_id": "4242", "user_login": "baduser", "user_name": "badbaduser", "message_id": "bad-message-id",
           "message": {"text": "x", "fragments": []}, "reason": "blocked_term", "automod": null,
           "blocked_term": {"terms_found": [{"term_id": "123", "owner_broadcaster_user_id": "1337",
             "owner_broadcaster_user_login": "blah", "owner_broadcaster_user_name": "blahblah", "boundary": {"start_pos": 0, "end_pos": 30}}]},
           "status": "Approved", "held_at": "2022-12-02T15:00:00.00Z"}""") as ModEvent.AutoModResolved
        assertEquals("approved", update.status)
        assertEquals("The_Mod", update.moderator?.display)
    }

    @Test
    fun `unban request create and resolve`() {
        val created = parse(ModTypes.UNBAN_REQUEST_CREATE, """{"id": "60", "broadcaster_user_id": "1337",
            "broadcaster_user_login": "cool_user", "broadcaster_user_name": "Cool_User", "user_id": "1339",
            "user_login": "not_cool_user", "user_name": "Not_Cool_User", "text": "unban me",
            "created_at": "2023-11-16T10:11:12.634234626Z"}""") as ModEvent.UnbanRequested
        assertEquals("60", created.requestId)
        assertEquals("unban me", created.text)
        assertEquals("not_cool_user", created.user.login)

        val resolved = parse(ModTypes.UNBAN_REQUEST_RESOLVE, """{"id": "60", "broadcaster_user_id": "1337",
            "broadcaster_user_login": "cool_user", "broadcaster_user_name": "Cool_User", "moderator_user_id": "1337",
            "moderator_user_login": "cool_user", "moderator_user_name": "Cool_User", "user_id": "1339",
            "user_login": "not_cool_user", "user_name": "Not_Cool_User", "resolution_text": "no", "status": "denied"}""") as ModEvent.UnbanResolved
        assertEquals("denied", resolved.status)
        assertEquals("no", resolved.resolutionText)
        assertEquals("1337", resolved.moderator?.id)
    }

    @Test
    fun `suspicious user message`() {
        val e = parse(ModTypes.SUSPICIOUS_MESSAGE, """{"broadcaster_user_id": "1050263432", "broadcaster_user_name": "dcf9e9e9d0b84b6d9b4a",
            "broadcaster_user_login": "dcf9e9e9d0b84b6d9b4a", "user_id": "1050263434", "user_name": "4a46e2cf2ec34c62a5c6",
            "user_login": "4a46e2cf2ec34c62a5c6", "low_trust_status": "active_monitoring", "shared_ban_channel_ids": ["100", "200"],
            "types": ["ban_evader"], "ban_evasion_evaluation": "likely",
            "message": {"message_id": "101010", "text": "bad stuff pogchamp", "fragments": [
              {"type": "emote", "text": "bad stuff", "cheermote": null, "emote": {"id": "899", "emote_set_id": "1"}}]}}""") as ModEvent.SuspiciousMessage
        assertEquals("active_monitoring", e.lowTrustStatus)
        assertEquals(listOf("ban_evader"), e.types)
        assertEquals("likely", e.banEvasion)
        assertEquals(listOf("100", "200"), e.sharedBanChannelIds)
        assertEquals("101010", e.messageId)
        assertEquals("bad stuff pogchamp", e.text)
    }

    @Test
    fun `shield mode and unknown types`() {
        val begin = parse(ModTypes.SHIELD_BEGIN, """{"broadcaster_user_id": "12345", "moderator_user_id": "98765",
            "moderator_user_login": "simplysimple", "moderator_user_name": "SimplySimple", "started_at": "2022-07-26T17:00:03Z"}""") as ModEvent.ShieldMode
        assertTrue(begin.active)
        assertFalse((parse(ModTypes.SHIELD_END, """{"broadcaster_user_id": "12345"}""") as ModEvent.ShieldMode).active)
        assertNull(parse("channel.follow", """{"broadcaster_user_id": "1"}"""))
    }

    @Test
    fun `a full websocket frame reaches the parser`() {
        val frame = """{"metadata":{"message_id":"m","message_type":"notification","message_timestamp":"2026-11-23T10:11:12Z",
            "subscription_type":"channel.unban_request.create","subscription_version":"1"},
            "payload":{"subscription":{"id":"s","status":"enabled","type":"channel.unban_request.create","version":"1",
              "condition":{"broadcaster_user_id":"1337","moderator_user_id":"1338"},"transport":{"method":"websocket","session_id":"x"}},
            "event":{"id":"60","broadcaster_user_id":"1337","user_id":"1339","user_login":"u","user_name":"U","text":"pls","created_at":"2026-11-23T10:11:12Z"}}}"""
        val n = EventSubMessage.parse(frame) as EventSubMessage.Notification
        assertEquals(mapOf("broadcaster_user_id" to "1337", "moderator_user_id" to "1338"), n.condition)
        val e = ModEventParser.parse(n.subscriptionType, n.event, n.timestamp) as ModEvent.UnbanRequested
        assertEquals("pls", e.text)
    }

    @Test
    fun `chat modes follow mod actions, and lockdown undoes only itself`() {
        val action = { name: String, slow: Int?, follow: Int? ->
            ModEvent.Action("1", name, app.ultraviolet.twitch.moderation.UserRef("2", "m", "M"), null, null, null, null, null,
                slow, follow, emptyList(), null, null, "")
        }
        var s = ChatSettings(slowMode = false, subscriberMode = true)
        s = s.after(action("slow", 20, null)).after(action("followers", null, 30)).after(action("subscribersoff", null, null))
        assertTrue(s.slowMode)
        assertEquals(20, s.slowModeSeconds)
        assertTrue(s.followerMode)
        assertEquals(30, s.followerModeMinutes)
        assertFalse(s.subscriberMode)
        assertFalse(s.after(action("followersoff", null, null)).followerMode)

        val lock = Lockdown.apply()
        assertEquals(true, lock.followerMode)
        assertEquals(true, lock.emoteMode)
        val undo = Lockdown.restore(ChatSettings(followerMode = false, emoteMode = false, slowMode = true))
        assertEquals(false, undo.followerMode)
        assertNull(undo.followerModeMinutes)
        assertEquals(false, undo.emoteMode)
        assertNull("slow mode was not touched", undo.slowMode)
    }
}

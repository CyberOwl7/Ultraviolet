package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatParser
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.IrcChatMapper
import app.ultraviolet.twitch.chat.IrcMessage
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeKinds
import app.ultraviolet.twitch.chat.SharedChatEvents
import app.ultraviolet.twitch.eventsub.EventSubMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared Chat, chat notices and the other chat events, from EventSub JSON and IRC lines. */
class ChatEventsTest {
    private fun notification(json: String) = EventSubMessage.parse(json) as EventSubMessage.Notification

    private fun parse(json: String): ChatEvent? = notification(json).let { ChatParser.parse(it.subscriptionType, it.event, it.timestamp) }

    @Test fun `a shared chat message keeps its source channel, message id and badges`() {
        val e = parse(ChatFixtures.sharedChatMessage) as ChatEvent.Message
        val m = e.message
        assertEquals("1971641", m.channelId)
        assertEquals("112233", m.sourceChannelId)
        assertEquals("112233", m.originChannelId)
        assertTrue(m.isFromOtherChannel)
        assertEquals("src-msg-1", m.sourceMessageId)
        assertEquals(listOf("subscriber" to "3012"), m.sourceBadges!!.map { it.setId to it.id })
        // What Twitch shows: the badges from the channel it was sent in.
        assertEquals(m.sourceBadges, m.shownBadges)
        assertEquals(listOf("vip" to "1"), m.badges.map { it.setId to it.id })
        assertEquals("reward-42", m.rewardId)
    }

    @Test fun `a normal message has no source and shows its own badges`() {
        val m = (parse(Fixtures.chatMessageFrame()) as ChatEvent.Message).message
        assertNull(m.sourceChannelId)
        assertFalse(m.isFromOtherChannel)
        assertEquals("1971641", m.originChannelId)
        assertEquals(m.badges, m.shownBadges)
        assertNull(m.rewardId)
    }

    @Test fun `shared chat session begin, update and end`() {
        val begin = parse(ChatFixtures.sharedChatBegin) as ChatEvent.SharedChatChanged
        val s = begin.session!!
        assertEquals("sess-1", s.sessionId)
        assertEquals("1971641", s.hostId)
        assertEquals(listOf("1971641", "112233"), s.participantIds)
        assertEquals("otherstreamer", s.participants[1].login)
        val end = parse(ChatFixtures.sharedChatEnd) as ChatEvent.SharedChatChanged
        assertNull(end.session)
        assertEquals(3, SharedChatEvents.specs("1").size)
        assertTrue(SharedChatEvents.specs("1").all { it.condition == mapOf("broadcaster_user_id" to "1") })
    }

    @Test fun `resub notice with message and params`() {
        val n = parse(ChatFixtures.notice("resub", """"resub":{"cumulative_months":10,"duration_months":0,"streak_months":4,"sub_tier":"2000","is_prime":false,"is_gift":false}""", userText = "ten months!")) as ChatEvent.Notice
        assertEquals(NoticeCategory.RESUB, n.info.category)
        assertEquals("10", n.info.params["months"])
        assertEquals("4", n.info.params["streak_months"])
        assertEquals("2000", n.info.params["tier"])
        assertEquals("viewer32", n.info.login)
        assertEquals("ten months!", n.userMessage!!.text)
        assertEquals("Viewer32 subscribed", n.text)
    }

    @Test fun `eventsub watch streak share with its count and message`() {
        val n = parse(ChatFixtures.notice("watch_streak", """"watch_streak":{"streak_count":360,"channel_points_awarded":450}""", userText = "Shork is best boy")) as ChatEvent.Notice
        assertEquals(NoticeCategory.WATCH_STREAK, n.info.category)
        assertEquals("360", n.info.params["milestone"])
        assertEquals("Shork is best boy", n.userMessage!!.text)
    }

    @Test fun `raid, announcement, community gift, charity and shared notices`() {
        val raid = parse(ChatFixtures.notice("raid", """"raid":{"user_id":"5","user_name":"Raider","user_login":"raider","viewer_count":321,"profile_image_url":"https://x/p.png"}""")) as ChatEvent.Notice
        assertEquals(NoticeCategory.RAID, raid.info.category)
        assertEquals("321", raid.info.params["viewers"])
        assertEquals("Raider", raid.info.params["raider"])
        assertEquals("https://x/p.png", raid.info.params["avatar"])

        val announcement = parse(ChatFixtures.notice("announcement", """"announcement":{"color":"PURPLE"}""", userText = "hello all")) as ChatEvent.Notice
        assertEquals(NoticeCategory.ANNOUNCEMENT, announcement.info.category)
        assertEquals("PURPLE", announcement.info.params["color"])
        assertEquals(0xFF9147FF, NoticeKinds.announcementColor("purple"))
        assertNull(NoticeKinds.announcementColor("PRIMARY"))

        val gift = parse(ChatFixtures.notice("community_sub_gift", """"community_sub_gift":{"id":"g1","total":5,"sub_tier":"1000","cumulative_total":null}""")) as ChatEvent.Notice
        assertEquals(NoticeCategory.COMMUNITY_GIFT, gift.info.category)
        assertEquals("5", gift.info.params["total"])
        assertFalse("cumulative_total" in gift.info.params)

        val charity = parse(ChatFixtures.notice("charity_donation", """"charity_donation":{"charity_name":"Good Cause","amount":{"value":1550,"decimal_place":2,"currency":"USD"}}""")) as ChatEvent.Notice
        assertEquals(NoticeCategory.CHARITY, charity.info.category)
        assertEquals("15.50 USD", charity.info.params["amount"])
        assertEquals("Good Cause", charity.info.params["charity"])

        val bits = parse(ChatFixtures.notice("bits_badge_tier", """"bits_badge_tier":{"tier":1000}""")) as ChatEvent.Notice
        assertEquals("1000", bits.info.params["bits_tier"])

        val shared = parse(ChatFixtures.notice("shared_chat_sub", """"shared_chat_sub":{"sub_tier":"1000","is_prime":true,"duration_months":1}""", source = "112233")) as ChatEvent.Notice
        assertEquals(NoticeCategory.SUB, shared.info.category)
        assertEquals("112233", shared.info.sourceChannelId)
        assertEquals("112233", shared.info.originChannelId)
    }

    @Test fun `newer notices, and ones without a sentence from Twitch`() {
        val charity = parse(ChatFixtures.notice("charity_donation", """"charity_donation":{"charity_name":"Good Cause","amount":{"value":1550,"decimal_places":2,"currency":"USD"}}""")) as ChatEvent.Notice
        assertEquals("15.50 USD", charity.info.params["amount"])
        val streak = parse(ChatFixtures.notice("watch_streak", """"watch_streak":{"streak_count":5,"channel_points_awarded":350}""")) as ChatEvent.Notice
        assertEquals("5", streak.info.params["milestone"])
        assertEquals("350", streak.info.params["reward"])
        assertEquals(NoticeCategory.MODIVERSARY, NoticeKinds.categoryOf("shared_chat_modiversary"))
        assertEquals(NoticeCategory.GIFTED_DROPS, NoticeKinds.categoryOf("gifted_drops_summary"))

        fun usernotice(tags: String) = IrcChatMapper.toEvent(IrcMessage.parse("@id=n;login=a;display-name=A;room-id=1;$tags :tmi.twitch.tv USERNOTICE #c")!!) as ChatEvent.Notice
        assertEquals("A has been a moderator here for 12 months", usernotice("msg-id=modiversary;msg-param-months=12").text)
        assertEquals("Twitch's words", usernotice("msg-id=modiversary;msg-param-months=12;system-msg=Twitch's\\swords").text)
        assertEquals(NoticeCategory.OTHER, usernotice("msg-id=viewermilestone;msg-param-category=other;msg-param-value=3").info.category)
        assertEquals(NoticeCategory.WATCH_STREAK, usernotice("msg-id=viewermilestone;msg-param-category=watch-streak;msg-param-value=3").info.category)
        assertEquals("Something new happened in chat", NoticeKinds.fallbackText("unknown", "", emptyMap()))
        assertEquals("Announcement", NoticeKinds.fallbackText("shared_chat_announcement", "A", emptyMap()))
        assertEquals("A gifted drops to 1 viewer", NoticeKinds.fallbackText("gifted_drops_summary", "A", mapOf("total" to "1")))
    }

    @Test fun `a GIF from EventSub`() {
        fun fragments(gif: String) = ChatParser.message(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"message_id":"m","message":{"text":"[Yes GIF by A]","fragments":[{"type":"gif","text":"[Yes GIF by A]","emote":null,"gif":$gif}]}}""",
            ) as kotlinx.serialization.json.JsonObject,
            "2026-12-23T10:00:00Z",
        ).fragments
        assertEquals(listOf<Fragment>(Fragment.Gif("[Yes GIF by A]", "x", "https://media.giphy.com/x.gif?a=b")), fragments("""{"id":"x","url":"https://media.giphy.com/x.gif?a=b"}"""))
        assertEquals(listOf<Fragment>(Fragment.Text("[Yes GIF by A]")), fragments("null"))
    }

    @Test fun `chat modes as a line`() {
        fun modes(json: String) = ChatParser.chatModes(kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject)
        assertEquals("Chat modes are off: everyone can chat", modes("""{"emote_mode":false,"slow_mode":false,"slow_mode_wait_time_seconds":null}"""))
        assertEquals(
            "Chat is now: followers only (1 day), slow mode (30 s)",
            modes("""{"follower_mode":true,"follower_mode_duration_minutes":1440,"slow_mode":true,"slow_mode_wait_time_seconds":30}"""),
        )
        assertEquals("Chat is now: followers only", modes("""{"follower_mode":true,"follower_mode_duration_minutes":0}"""))
    }

    @Test fun `slow mode's seconds come with the chat modes`() {
        fun info(json: String) = ChatParser.parse("channel.chat_settings.update", kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject, "") as ChatEvent.Info
        assertEquals(30, info("""{"slow_mode":true,"slow_mode_wait_time_seconds":30}""").slowSeconds)
        assertEquals(0, info("""{"slow_mode":false,"slow_mode_wait_time_seconds":null}""").slowSeconds)
    }

    @Test fun `notice kinds from both protocols`() {
        assertEquals(NoticeCategory.COMMUNITY_GIFT, NoticeKinds.categoryOf("submysterygift"))
        assertEquals(NoticeCategory.GIFT, NoticeKinds.categoryOf("shared_chat_sub_gift"))
        assertEquals(NoticeCategory.UPGRADE, NoticeKinds.categoryOf("anongiftpaidupgrade"))
        assertEquals(NoticeCategory.WATCH_STREAK, NoticeKinds.categoryOf("viewermilestone"))
        assertEquals(NoticeCategory.WATCH_STREAK, NoticeKinds.categoryOf("watch_streak"))
        assertEquals(NoticeCategory.OTHER, NoticeKinds.categoryOf("something_new"))
        assertTrue(NoticeCategory.COMMUNITY_GIFT.isGift)
    }

    // ---- IRC (guests and recent-messages) ----------------------------------------------------------------------

    @Test fun `irc shared chat tags`() {
        val line = "@badges=vip/1;source-badges=subscriber/6,premium/1;source-id=orig-1;source-room-id=777;room-id=1001;" +
            "id=local-1;user-id=42;display-name=Bob;custom-reward-id=r-9;tmi-sent-ts=1732400000000 " +
            ":bob!bob@bob.tmi.twitch.tv PRIVMSG #channel :hi from over there"
        val m = (IrcChatMapper.toEvent(IrcMessage.parse(line)!!) as ChatEvent.Message).message
        assertEquals("1001", m.channelId)
        assertEquals("777", m.sourceChannelId)
        assertEquals("orig-1", m.sourceMessageId)
        assertEquals(listOf("subscriber", "premium"), m.shownBadges.map { it.setId })
        assertEquals("r-9", m.rewardId)
        assertEquals("channel", IrcMessage.parse(line)!!.channel)

        // The room's own messages carry source-room-id = room-id: not "from another channel".
        val own = "@source-room-id=1001;source-id=x;room-id=1001;id=y;user-id=1 :a!a@a.tmi.twitch.tv PRIVMSG #channel :hey"
        val o = (IrcChatMapper.toEvent(IrcMessage.parse(own)!!) as ChatEvent.Message).message
        assertNull(o.sourceChannelId)
        assertNull(o.sourceMessageId)
    }

    @Test fun `irc notices - watch streak, shared chat notice and gifts`() {
        val streak = IrcChatMapper.toEvent(
            IrcMessage.parse(
                "@id=n1;login=bob;display-name=Bob;user-id=42;room-id=1001;msg-id=viewermilestone;msg-param-category=watch-streak;" +
                    "msg-param-value=7;msg-param-copoReward=450;system-msg=Bob\\swatched\\s7\\sconsecutive\\sstreams :tmi.twitch.tv USERNOTICE #channel :yay",
            )!!,
        ) as ChatEvent.Notice
        assertEquals(NoticeCategory.WATCH_STREAK, streak.info.category)
        assertEquals("7", streak.info.params["milestone"])
        assertEquals("450", streak.info.params["reward"])
        assertEquals("watch-streak", streak.info.params["category"])
        assertEquals("bob", streak.info.login)

        val shared = IrcChatMapper.toEvent(
            IrcMessage.parse(
                "@id=n2;login=c;room-id=1001;source-room-id=777;msg-id=sharedchatnotice;source-msg-id=resub;" +
                    "msg-param-cumulative-months=5;msg-param-sub-plan=1000 :tmi.twitch.tv USERNOTICE #channel",
            )!!,
        ) as ChatEvent.Notice
        assertEquals("resub", shared.kind)
        assertEquals(NoticeCategory.RESUB, shared.info.category)
        assertEquals("777", shared.info.sourceChannelId)
        assertEquals("5", shared.info.params["months"])

        val gift = IrcChatMapper.toEvent(
            IrcMessage.parse("@id=n3;login=g;room-id=1;msg-id=submysterygift;msg-param-mass-gift-count=20;msg-param-sender-count=100 :tmi.twitch.tv USERNOTICE #c")!!,
        ) as ChatEvent.Notice
        assertEquals("20", gift.info.params["total"])
        assertEquals("100", gift.info.params["cumulative_total"])
    }

    @Test fun `a whole-chat clear from another shared channel is ignored`() {
        assertNull(IrcChatMapper.toEvent(IrcMessage.parse("@room-id=1;source-room-id=2 :tmi.twitch.tv CLEARCHAT #c")!!))
        assertEquals(ChatEvent.ChatCleared, IrcChatMapper.toEvent(IrcMessage.parse("@room-id=1 :tmi.twitch.tv CLEARCHAT #c")!!))
    }

    @Test fun `chat subscriptions add shared chat, and own-channel activity only for the broadcaster`() {
        val viewer = ChatRepository.specs("100", "200").map { it.type }
        assertTrue("channel.shared_chat.begin" in viewer)
        assertFalse(viewer.any { it.startsWith("channel.poll") })
        val own = ChatRepository.specs("100", "100").map { it.type }
        assertTrue("channel.poll.begin" in own && "channel.prediction.lock" in own)
        assertTrue("channel.channel_points_custom_reward_redemption.add" in own)
    }
}

object ChatFixtures {
    private fun frame(type: String, event: String) = """
        {"metadata":{"message_id":"x","message_type":"notification","message_timestamp":"2026-11-25T10:00:00Z",
          "subscription_type":"$type","subscription_version":"1"},
         "payload":{"subscription":{"id":"s","status":"enabled","type":"$type","version":"1",
            "condition":{"broadcaster_user_id":"1971641"},"transport":{"method":"websocket","session_id":"s-1"},
            "created_at":"2026-11-25T10:00:00Z","cost":0},
          "event":$event}}
    """.trimIndent()

    val sharedChatMessage = frame(
        "channel.chat.message",
        """{"broadcaster_user_id":"1971641","broadcaster_user_login":"streamer","broadcaster_user_name":"Streamer",
            "chatter_user_id":"4145994","chatter_user_login":"viewer32","chatter_user_name":"Viewer32",
            "message_id":"local-1","message":{"text":"hello","fragments":[{"type":"text","text":"hello","cheermote":null,"emote":null,"mention":null}]},
            "color":"","badges":[{"set_id":"vip","id":"1","info":""}],"message_type":"text","cheer":null,"reply":null,
            "channel_points_custom_reward_id":"reward-42",
            "source_broadcaster_user_id":"112233","source_broadcaster_user_login":"otherstreamer","source_broadcaster_user_name":"OtherStreamer",
            "source_message_id":"src-msg-1","source_badges":[{"set_id":"subscriber","id":"3012","info":"12"}],"is_source_only":false}""",
    )

    val sharedChatBegin = frame(
        "channel.shared_chat.begin",
        """{"session_id":"sess-1","broadcaster_user_id":"1971641","broadcaster_user_name":"Streamer","broadcaster_user_login":"streamer",
            "host_broadcaster_user_id":"1971641","host_broadcaster_user_name":"Streamer","host_broadcaster_user_login":"streamer",
            "participants":[
              {"broadcaster_user_id":"1971641","broadcaster_user_name":"Streamer","broadcaster_user_login":"streamer"},
              {"broadcaster_user_id":"112233","broadcaster_user_name":"OtherStreamer","broadcaster_user_login":"otherstreamer"}]}""",
    )

    val sharedChatEnd = frame(
        "channel.shared_chat.end",
        """{"session_id":"sess-1","broadcaster_user_id":"1971641","broadcaster_user_name":"Streamer","broadcaster_user_login":"streamer",
            "host_broadcaster_user_id":"1971641","host_broadcaster_user_name":"Streamer","host_broadcaster_user_login":"streamer"}""",
    )

    fun notice(type: String, details: String, userText: String = "", source: String? = null) = frame(
        "channel.chat.notification",
        """{"broadcaster_user_id":"1971641","broadcaster_user_name":"Streamer","broadcaster_user_login":"streamer",
            "chatter_user_id":"4145994","chatter_user_login":"viewer32","chatter_user_name":"Viewer32","chatter_is_anonymous":false,
            "color":"#FF0000","badges":[],"system_message":"Viewer32 subscribed","message_id":"n-$type",
            "message":{"text":"$userText","fragments":[]},"notice_type":"$type",
            "source_broadcaster_user_id":${source?.let { "\"$it\"" } ?: "null"},
            $details}""",
    )
}

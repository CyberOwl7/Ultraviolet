package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.moderation.ChatCommand
import app.ultraviolet.twitch.moderation.ChatCommands
import app.ultraviolet.twitch.moderation.CommandParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCommandsTest {
    private fun ok(text: String) = (ChatCommands.parse(text) as CommandParse.Ok).command

    @Test
    fun `recognises commands but not double slashes`() {
        assertTrue(ChatCommands.isCommand("/ban x"))
        assertTrue(ChatCommands.isCommand("  /clear"))
        assertFalse(ChatCommands.isCommand("//not a command"))
        assertFalse(ChatCommands.isCommand("/"))
        assertFalse(ChatCommands.isCommand("hello /ban"))
    }

    @Test
    fun `ban and unban`() {
        assertEquals(ChatCommand.Ban("spammer", "buying followers"), ok("/ban @Spammer buying followers"))
        assertEquals(ChatCommand.Ban("spammer", null), ok("/ban spammer"))
        assertEquals(ChatCommand.Unban("spammer"), ok("/unban spammer"))
        assertEquals(ChatCommand.Unban("spammer"), ok("/untimeout @spammer"))
        assertTrue(ChatCommands.parse("/ban") is CommandParse.Usage)
        assertTrue(ChatCommands.parse("/ban not-a-login!") is CommandParse.Usage)
    }

    @Test
    fun `timeouts default to ten minutes and take Twitch durations`() {
        assertEquals(ChatCommand.Timeout("u", 600, null), ok("/timeout u"))
        assertEquals(ChatCommand.Timeout("u", 30, null), ok("/timeout u 30"))
        assertEquals(ChatCommand.Timeout("u", 600, "caps"), ok("/timeout u 10m caps"))
        assertEquals(ChatCommand.Timeout("u", 5400, null), ok("/timeout u 1h30m"))
        assertEquals(ChatCommand.Timeout("u", 1_209_600, null), ok("/timeout u 2w"))
        // A reason that isn't a duration keeps the default length.
        assertEquals(ChatCommand.Timeout("u", 600, "caps lock"), ok("/timeout u caps lock"))
        assertTrue(ChatCommands.parse("/timeout u 3w") is CommandParse.Usage)
        assertTrue(ChatCommands.parse("/timeout u 0") is CommandParse.Usage)
    }

    @Test
    fun `suspicious users`() {
        assertEquals(ChatCommand.Suspect("u", Suspicion.Monitored), ok("/monitor @U"))
        assertEquals(ChatCommand.Suspect("u", Suspicion.Restricted), ok("/restrict u"))
        assertEquals(ChatCommand.Suspect("u", null), ok("/unmonitor u"))
        assertEquals(ChatCommand.Suspect("u", null), ok("/unrestrict u"))
        assertEquals("/restrict <user>", (ChatCommands.parse("/restrict") as CommandParse.Usage).usage)
    }

    @Test
    fun `warn needs a reason`() {
        assertEquals(ChatCommand.Warn("u", "be nice"), ok("/warn u be nice"))
        val usage = ChatCommands.parse("/warn u") as CommandParse.Usage
        assertEquals("/warn <user> <reason>", usage.usage)
    }

    @Test
    fun `chat modes`() {
        assertEquals(ChatCommand.Slow(30), ok("/slow"))
        assertEquals(ChatCommand.Slow(10), ok("/slow 10"))
        assertEquals(ChatCommand.Slow(null), ok("/slowoff"))
        assertTrue(ChatCommands.parse("/slow 2") is CommandParse.Usage)
        assertEquals(ChatCommand.Followers(0), ok("/followers"))
        assertEquals(ChatCommand.Followers(10), ok("/followers 10"))
        assertEquals(ChatCommand.Followers(10), ok("/followers 10m"))
        assertEquals(ChatCommand.Followers(1440), ok("/followers 1d"))
        assertEquals(ChatCommand.Followers(43200), ok("/followers 1mo"))
        assertEquals(ChatCommand.Followers(null), ok("/followersoff"))
        assertTrue(ChatCommands.parse("/followers 4mo") is CommandParse.Usage)
        assertEquals(ChatCommand.Subscribers(true), ok("/subscribers"))
        assertEquals(ChatCommand.Subscribers(false), ok("/SubscribersOff"))
        assertEquals(ChatCommand.EmoteOnly(true), ok("/emoteonly"))
        assertEquals(ChatCommand.EmoteOnly(false), ok("/emoteonlyoff"))
        assertEquals(ChatCommand.UniqueChat(true), ok("/uniquechat"))
        assertEquals(ChatCommand.Shield(true), ok("/shield"))
        assertEquals(ChatCommand.Clear, ok("/clear"))
    }

    @Test
    fun `announcements keep the text and take a color`() {
        assertEquals(ChatCommand.Announce("Stream starts  now!", "primary"), ok("/announce Stream starts  now!"))
        assertEquals(ChatCommand.Announce("hi", "purple"), ok("/announcepurple hi"))
        assertTrue(ChatCommands.parse("/announce") is CommandParse.Usage)
        assertEquals(CommandParse.Unknown("announcepink"), ChatCommands.parse("/announcepink hi"))
        assertEquals(CommandParse.Unknown("me"), ChatCommands.parse("/me waves"))
    }

    @Test
    fun `durations`() {
        assertEquals(90, ChatCommands.parseDuration("90", 1))
        assertEquals(5400, ChatCommands.parseDuration("90", 60))
        assertEquals(86_400 + 7200, ChatCommands.parseDuration("1d2h", 1))
        assertNull(ChatCommands.parseDuration("10x", 1))
        assertNull(ChatCommands.parseDuration("abc", 1))
        assertNull(ChatCommands.parseDuration("99999999999", 60))
        assertNull(ChatCommands.parseDuration("99999999999999999999s", 1))
        assertNull(ChatCommands.parseDuration("9223372036854775807w", 1))
    }
}

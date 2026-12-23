package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFilterRulesTest {
    private fun msg(text: String, login: String = "viewer") = ChatMessage(
        id = "1", channelId = "c", userId = "u", login = login, displayName = login, color = "", badges = emptyList(),
        fragments = emptyList(), text = text, messageType = "text", bits = 0, reply = null, sourceChannelId = null,
        timestamp = "2026-12-13T00:00:00Z",
    )

    private val rules = ChatFilterSettings.Texts(
        highlightWords = "speedrun\ngg*\n\n  /pb\\s+\\d+/  ",
        highlightUsers = "@FriendOne",
        hideWords = "spoiler",
        hideUsers = "nightbot\nStreamElements",
    ).rules()

    @Test fun `whole words, ignoring case`() {
        assertTrue(rules.highlights(msg("Nice SPEEDRUN!")))
        assertFalse(rules.highlights(msg("speedrunning is fun")))
    }

    @Test fun `star matches any letters`() {
        assertTrue(rules.highlights(msg("ggwp")))
        assertTrue(rules.highlights(msg("gg")))
        assertFalse(rules.highlights(msg("eggs")))
    }

    @Test fun `slashes make a regular expression`() {
        assertTrue(rules.highlights(msg("new pb 42 lets go")))
        assertFalse(rules.highlights(msg("pb soon")))
    }

    @Test fun `chatters by name, without at sign or case`() {
        assertTrue(rules.highlights(msg("hi", login = "friendone")))
        assertTrue(rules.hides(msg("!commands", login = "streamelements")))
        assertFalse(rules.hides(msg("hello", login = "friendone")))
    }

    @Test fun `hidden words`() {
        assertTrue(rules.hides(msg("SPOILER: he wins")))
        assertFalse(rules.hides(msg("spoilers are fine")))
    }

    @Test fun `a broken expression is ignored`() {
        val r = ChatFilterSettings.Texts(hideWords = "/([/").rules()
        assertFalse(r.hides(msg("anything")))
    }

    @Test fun `expressions that could take forever are ignored`() {
        for (slow in listOf("(a+)+$", "(\\w+\\s?)*!", "([a-z]*)*", "((ab)+c?)+", "(a{2,}){2,}", "(?:x+)+y", ".*a.*b.*c.*d"))
            assertTrue(slow, ChatFilterRules.slow(slow))
        val r = ChatFilterSettings.Texts(hideWords = "/(a+)+$/").rules()
        assertFalse(r.hides(msg("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!")))
    }

    @Test fun `ordinary expressions are fine`() {
        for (fine in listOf("pb\\s+\\d+", "(foo|bar)+", "^!\\w+", "a+b+c+", "[+*(]+x", "\\(a+\\)+", "(ha){2,}", "(\\d{1,3})+", "free.*(nitro|skins)", "(a+)?b"))
            assertFalse(fine, ChatFilterRules.slow(fine))
    }

    @Test fun `a line of only wildcards hides nothing`() {
        val r = ChatFilterSettings.Texts(hideWords = "*\n**").rules()
        assertFalse(r.hides(msg("anything")))
    }
}

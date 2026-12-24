package app.ultraviolet.chat

import app.ultraviolet.twitch.chat.ChatMessage
import org.junit.Assert.assertEquals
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
            assertTrue(slow, SlowPatterns.slow(slow))
        val r = ChatFilterSettings.Texts(hideWords = "/(a+)+$/").rules()
        assertFalse(r.hides(msg("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa!")))
    }

    @Test fun `expressions that fit the same text in many ways are ignored`() {
        val slow = listOf(
            "(a|aa)+x", "(a|a)*x", "(\\w|\\d)+x", "(?:ha|h.)+x", "(aa?)+x", "(\\d{1,3})+x", "((a|b)|a)+x", "(|a)+x", "(ab?b?)+x", "(\\Qa\\E|A)+x",
            "\\w+a\\w+a\\w+x", "\\w+a\\w+a\\w+$", "\\w+\\w+\\w+x", "(\\w+)(\\w+)(\\w+)x", "\\w+a?\\w+a?\\w+x", "[a-z]+[a-f]+[a-c]+x", "a+a+a+a+x", "\\S+a[ab]+a.+x",
            "\\d+1\\d+1\\d+1", "(ha)+h(ha)+h(ha)+x",
        )
        for (regex in slow) assertTrue(regex, SlowPatterns.slow(regex))
        for (regex in listOf("(foo|bar)+x", "(ha ?)+!", "(haha|lol|ha!)+x", "(\\d{2},)+x", "\\w+\\s+\\w+", "\\d+\\.\\d+\\.\\d+\\.\\d+", "https?://\\S+", "[a-z]+[0-9]+", ".*a.*b.*", "a.*b.*c|d.*e.*f|g.*h.*i", "\\w+@\\w+\\.\\w+ !", "(?i)(?<w>gg)+", "\\p{Lu}{5,}", "a{2}", "x{,3}"))
            assertFalse(regex, SlowPatterns.slow(regex))
    }

    @Test fun `half-written expressions don't break the check`() {
        for (regex in listOf("(", ")", "(?", "(?<", "[", "[^", "[]", "\\", "a{", "\\p{", "\\Q", "\\Qa", "|", "+", "(|", "x{1", "((", "?)")) SlowPatterns.slow(regex)
    }

    @Test fun `what is let through is quick on any message`() {
        val texts = listOf("a".repeat(500), "ab".repeat(250), "a ".repeat(250), "ha".repeat(250), "1".repeat(500), "1.".repeat(250))
        val patterns = listOf(
            "(foo|bar)+x", "(ha ?)+!", ".*a.*b!", "\\w+a\\w+!", "\\w+a\\w+$", "\\w+\\s+\\w+\\s+\\w+\\s!", "\\d+\\.\\d+\\.\\d+\\.\\d+!", "[a-z]+[a-f]+!", "(a{2})+!", "(ha)+h(ha)+!",
        ).onEach { assertFalse(it, SlowPatterns.slow(it)) }.map { Regex(it) } + ChatFilterRules.pattern("*a*b*x")!! + ChatFilterRules.pattern("*a*a*a")!!
        for (regex in patterns) for (text in texts) {
            val start = System.nanoTime()
            regex.containsMatchIn("$text?")
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue("$regex on ${text.take(4)}…: $ms ms", ms < 3_000) // a fraction of a second, with room for a busy machine
            println("$regex on ${text.take(4)}…: $ms ms")
        }
    }

    @Test fun `too many wildcards in a word are ignored`() {
        val rules = ChatFilterSettings.Texts(hideWords = "a*a*a*a*a*a*a*b\n*free**nitro*x*").rules()
        assertFalse(rules.hides(msg("a".repeat(500))))
        assertTrue(rules.hides(msg("getfreexnitroxnow")))
        assertEquals(listOf("a*a*a*a*a*a*a*b", "/(a+)+x/", "/([/"), ChatFilterRules.ignored("a*a*a*a*a*a*a*b\nfree*\n/(a+)+x/\n/([/\n/a+x/"))
    }

    @Test fun `ordinary expressions are fine`() {
        for (fine in listOf("pb\\s+\\d+", "(foo|bar)+", "^!\\w+", "a+b+c+", "[+*(]+x", "\\(a+\\)+", "(ha){2,}", "free.*(nitro|skins)", "(a+)?b"))
            assertFalse(fine, SlowPatterns.slow(fine))
    }

    @Test fun `a line of only wildcards hides nothing`() {
        val r = ChatFilterSettings.Texts(hideWords = "*\n**").rules()
        assertFalse(r.hides(msg("anything")))
    }
}

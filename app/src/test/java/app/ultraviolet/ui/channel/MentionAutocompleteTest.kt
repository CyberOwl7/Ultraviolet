package app.ultraviolet.ui.channel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MentionAutocompleteTest {
    @Test
    fun queryIsTheAtWordUnderTheCursor() {
        assertEquals(MentionQuery(4, 8, "bo"), mentionQueryAt("hey @bob", 7))
        assertEquals(MentionQuery(0, 1, ""), mentionQueryAt("@", 1))
        assertNull(mentionQueryAt("hey bob", 7))
        assertNull(mentionQueryAt("mail@me", 7))
    }

    @Test
    fun latestChatterFirstAndBothNamesMatch() {
        val list = ChatterList()
        list.seen("alice", "Alice", 1)
        list.seen("bob", "Bob", 3)
        list.seen("ali_b", "アリ", 2) // a localized display name
        assertEquals(listOf("bob", "ali_b", "alice"), suggestMentions("", list.all).map { it.login })
        assertEquals(listOf("ali_b", "alice"), suggestMentions("ALI", list.all).map { it.login })
        // A localized display name isn't a mention: the login is written instead.
        assertEquals("ali_b", suggestMentions("ali_", list.all).single().mention)
        assertEquals("Alice", list.all.first { it.login == "alice" }.mention)
    }

    @Test
    fun afterAnAtLooserMatchesFollow() {
        val list = ChatterList()
        list.seen("dark2sam", "Dark2Sam", 1)
        list.seen("samwise", "Samwise", 2)
        list.seen("ibalsam", "ibalsam", 3)
        fun found(typed: String, loose: Boolean = true) = suggestMentions(typed, list.all, loose = loose).map { it.login }
        assertEquals(listOf("samwise", "dark2sam", "ibalsam"), found("sam")) // the start, a word inside, anywhere
        assertEquals(listOf("samwise"), found("sam", loose = false))
        assertEquals(listOf("dark2sam"), found("darksam")) // without its number
        assertEquals(listOf("samwise"), found("samwsi")) // a typo, as nobody else fits
        assertEquals(false, mentionQueryAt("hi sam", 6, plainWords = true)?.asked)
    }

    @Test
    fun aFinishedNameClosesTheRow() {
        val list = ChatterList()
        list.seen("bob", "Bob", 1)
        assertTrue(suggestMentions("bob", list.all).isEmpty())
    }

    @Test
    fun aNewerMessageMovesTheChatterUp() {
        val list = ChatterList()
        list.seen("a", "a", 1)
        list.seen("b", "b", 2)
        list.seen("a", "a", 3)
        list.seen("b", "b", 0) // an older (history) message doesn't move anyone back
        assertEquals(listOf("a", "b"), suggestMentions("", list.all).map { it.login })
    }

    @Test
    fun theChannelIsNeverDroppedToMakeRoom() {
        val list = ChatterList(max = 5, keep = "chan")
        list.seen("chan", "chan", 0) // the least recent, so it would go first
        for (i in 1..10) list.seen("u$i", "u$i", i.toLong())
        assertTrue(list.all.any { it.login == "chan" })
        assertTrue(list.all.none { it.login == "u1" })
    }
}

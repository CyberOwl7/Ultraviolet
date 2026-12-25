package app.ultraviolet.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupListTest {
    private val list = listOf(ChannelGroup("a", "Friends", setOf("1")), ChannelGroup("b", "Music"), ChannelGroup("c", "Speedruns"))

    @Test fun `a new group goes to the end with its name tidied`() {
        assertEquals(listOf("a", "b", "c", "d"), GroupList.add(list, "d", "  Late   night ").map { it.id })
        assertEquals("Late night", GroupList.add(list, "d", "  Late   night ").last().name)
        assertEquals(setOf("9"), GroupList.add(list, "d", "New", setOf("9")).last().members)
    }

    @Test fun `no empty names, no name twice, no more than the most`() {
        assertEquals(list, GroupList.add(list, "d", "   "))
        assertEquals(list, GroupList.add(list, "d", "friends"))
        val full = List(GroupList.MAX) { ChannelGroup("$it", "Group $it") }
        assertEquals(full, GroupList.add(full, "x", "One more"))
        assertEquals(GroupList.MAX_NAME, GroupList.add(list, "d", "x".repeat(99)).last().name.length)
    }

    @Test fun `renaming keeps to free names, and its own may change case`() {
        assertEquals("FRIENDS", GroupList.rename(list, "a", "FRIENDS").first().name)
        assertEquals(list, GroupList.rename(list, "a", "music"))
        assertEquals(list, GroupList.rename(list, "a", " "))
        assertTrue(GroupList.taken(list, " MUSIC "))
        assertFalse(GroupList.taken(list, "Music", except = "b"))
    }

    @Test fun `members and moves`() {
        assertEquals(setOf("1", "2"), GroupList.setMember(list, "a", "2", true).first().members)
        assertEquals(emptySet<String>(), GroupList.setMember(list, "a", "1", false).first().members)
        assertEquals(listOf("b", "a", "c"), GroupList.move(list, "a", 1).map { it.id })
        assertEquals(listOf("c", "a", "b"), GroupList.move(list, "c", -5).map { it.id })
        assertEquals(list, GroupList.move(list, "nope", 1))
    }
}

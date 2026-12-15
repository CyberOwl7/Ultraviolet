package app.ultraviolet.channels

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkContactsTest {
    @Test fun `a few replies or any raid makes the list, raids weigh more`() {
        var list = emptyList<Contact>()
        repeat(2) { list = NetworkContacts.reply(list, "chatty", "chatty", "Chatty", now = 1L + it) }
        assertEquals(emptyList<String>(), NetworkContacts.ranked(list).map { it.id }) // two replies aren't "a lot"
        list = NetworkContacts.reply(list, "chatty", "chatty", "Chatty", now = 3)
        list = NetworkContacts.raid(list, incoming = true, "raider", "raider", "Raider", now = 4)
        assertEquals(listOf("raider", "chatty"), NetworkContacts.ranked(list).map { it.id })
        assertEquals(3, list.first { it.id == "chatty" }.replies)
    }

    @Test fun `the same raid seen twice counts once, a later one again`() {
        var list = NetworkContacts.raid(emptyList(), incoming = false, "a", "a", "A", now = 0)
        list = NetworkContacts.raid(list, incoming = false, "a", "a", "A", now = 60_000) // chat and stream manager
        list = NetworkContacts.raid(list, incoming = true, "a", "a", "A", now = 60_000) // the other way counts
        assertEquals(1, list.single().raidsOut)
        assertEquals(1, list.single().raidsIn)
        list = NetworkContacts.raid(list, incoming = false, "a", "a", "A", now = NetworkContacts.RAID_DEDUPE_MS + 1)
        assertEquals(2, list.single().raidsOut)
    }
}

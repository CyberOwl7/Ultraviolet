package app.ultraviolet.drops

import app.ultraviolet.twitch.gql.DropCampaign
import app.ultraviolet.twitch.gql.DropsInventory
import app.ultraviolet.twitch.gql.TimedDrop
import app.ultraviolet.twitch.live.DropEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DropsStateTest {
    private fun drop(id: String, current: Int, required: Int, claimed: Boolean = false, instance: String? = null) =
        TimedDrop(id, "Drop $id", required, current, claimed, instance)

    private val inventory = DropsInventory(
        listOf(DropCampaign("c", "Campaign", "g", "Game", drops = listOf(drop("a", 60, 60, claimed = true, instance = "i-a"), drop("b", 10, 60), drop("c", 0, 120)))),
    )

    @Test fun `live progress adds minutes, never takes any away`() {
        val p = mapOf("b" to DropEvent.Progress("b", "42", 25, 60), "c" to DropEvent.Progress("c", "42", 0, 120))
        val v = DropsState.apply(inventory, p, emptyMap(), emptySet())
        assertEquals(25, v.drop("b")?.second?.currentMinutes)
        val back = DropsState.apply(inventory, mapOf("b" to DropEvent.Progress("b", "42", 5, 60)), emptyMap(), emptySet())
        assertEquals(10, back.drop("b")?.second?.currentMinutes)
    }

    @Test fun `a claim ID makes a drop claimable, a claim here makes it claimed`() {
        val earned = DropsState.apply(inventory, emptyMap(), mapOf("b" to "i-b"), emptySet())
        val b = earned.drop("b")!!.second
        assertTrue(b.claimable)
        assertEquals(listOf("b"), DropsState.toClaim(earned, emptySet()).map { it.second.id })
        assertTrue(DropsState.toClaim(earned, setOf("i-b")).isEmpty())
        val claimed = DropsState.apply(inventory, emptyMap(), mapOf("b" to "i-b"), setOf("b"))
        assertTrue(claimed.drop("b")!!.second.claimed)
        assertFalse(claimed.drop("b")!!.second.claimable)
    }

    @Test fun `the bar shows the channel's drop, not a claimed one`() {
        val bar = DropsState.channelDrop(inventory, "b", 30, 0)!!
        assertEquals("b", bar.drop?.id)
        assertEquals(30, bar.currentMinutes)
        assertEquals(60, bar.requiredMinutes)
        assertEquals(0.5f, bar.fraction)
        assertNull(DropsState.channelDrop(inventory, "a", 60, 60))
        assertNull(DropsState.channelDrop(inventory, null, 0, 0))
        // Not in the inventory yet: the session's numbers.
        val unknown = DropsState.channelDrop(inventory, "x", 7, 30)!!
        assertNull(unknown.drop)
        assertEquals(7, unknown.currentMinutes)
    }

    @Test fun `notes newest first, replaced by ID, capped`() {
        val n1 = DropNote("1", DropNote.Kind.Ready, "A", atMs = 1)
        val n2 = DropNote("2", DropNote.Kind.Claimed, "B", atMs = 2)
        val n1b = n1.copy(kind = DropNote.Kind.Claimed, atMs = 3)
        assertEquals(listOf("1", "2"), DropsState.add(DropsState.add(listOf(n1), n2), n1b).map { it.id })
        assertEquals(2, DropsState.add(listOf(n1, n2), DropNote("3", DropNote.Kind.Ready, "C", atMs = 4), max = 2).size)
    }
}

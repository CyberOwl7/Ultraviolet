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

    @Test fun `progress pops up in steps of five minutes, not when first seen`() {
        val steps = DropSteps()
        fun at(minutes: Int, id: String = "b") = steps.next(DropsState.channelDrop(inventory, id, minutes, 0)!!)?.drop?.currentMinutes
        assertNull(at(12))
        assertNull(at(16))
        assertEquals(17, at(17))
        assertNull(at(17))
        assertNull(at(21))
        assertEquals(30, at(30))
        assertNull(at(3, id = "c"))
        assertEquals(8, at(8, id = "c"))
        // All minutes there: the claim's own pop-up follows.
        assertNull(at(60))
    }

    @Test fun `an unlinked campaign's full drop still pops up, no claim follows`() {
        val inv = DropsInventory(listOf(DropCampaign("u", "Unlinked", "g", "Game", accountLinked = false, drops = listOf(drop("x", 50, 60)))))
        val steps = DropSteps()
        assertNull(steps.next(DropsState.channelDrop(inv, "x", 50, 60)!!))
        assertEquals(60, steps.next(DropsState.channelDrop(inv, "x", 60, 60)!!)?.drop?.currentMinutes)
    }

    @Test fun `notes newest first, replaced by ID, capped`() {
        val n1 = DropNote("1", DropNote.Kind.Ready, "A", atMs = 1)
        val n2 = DropNote("2", DropNote.Kind.Claimed, "B", atMs = 2)
        val n1b = n1.copy(kind = DropNote.Kind.Claimed, atMs = 3)
        assertEquals(listOf("1", "2"), DropsState.add(DropsState.add(listOf(n1), n2), n1b).map { it.id })
        assertEquals(2, DropsState.add(listOf(n1, n2), DropNote("3", DropNote.Kind.Ready, "C", atMs = 4), max = 2).size)
    }

    @Test fun `farm targets - active campaigns with a drop to earn, ending soonest first`() {
        val now = 1_000_000L
        fun campaign(id: String, end: Long?, drops: List<TimedDrop>, game: String? = "g", linked: Boolean? = null, status: String = "ACTIVE") =
            DropCampaign(id, id, game, "Game", status = status, endAtMillis = end, accountLinked = linked, drops = drops)
        val inv = DropsInventory(
            listOf(
                campaign("later", now + 5_000, listOf(drop("x", 0, 60))),
                campaign("soon", now + 1_000, listOf(drop("y", 10, 60))),
                campaign("done", now + 1_000, listOf(drop("z", 60, 60, claimed = true, instance = "i"))),
                campaign("ended", now - 1, listOf(drop("w", 0, 60))),
                campaign("unlinked", null, listOf(drop("v", 0, 60)), linked = false),
                campaign("nogame", null, listOf(drop("u", 0, 60)), game = null),
                campaign("upcoming", null, listOf(drop("t", 0, 60)), status = "UPCOMING"),
            ),
        )
        assertEquals(listOf("soon", "later"), DropsState.farmTargets(inv, now).map { it.id })
        assertTrue(DropsState.farmTargets(null, now).isEmpty())
    }

    @Test fun `an unlinked campaign's earned drop isn't claimable, and hidden it leaves the view until linked`() {
        val unlinked = DropCampaign("u", "Unlinked", "g", "Game", accountLinked = false, drops = listOf(drop("x", 60, 60, instance = "i-x"), drop("y", 0, 60)))
        val linked = DropCampaign("l", "Linked", "g", "Game", accountLinked = true, drops = listOf(drop("z", 60, 60, instance = "i-z")))
        val inv = DropsInventory(listOf(unlinked, linked))
        assertEquals(listOf("z"), inv.claimable.map { it.second.id })
        assertFalse(DropsState.channelDrop(inv, "x", 60, 60)!!.claimable)

        assertEquals("u", DropsState.linkReminder(inv, emptySet())?.id)
        assertNull(DropsState.linkReminder(inv, setOf("u")))

        val hidden = DropsState.hide(inv, setOf("u"))
        assertEquals(listOf("l"), hidden.inProgress.map { it.id })
        assertNull(DropsState.linkReminder(hidden, emptySet()))
        assertEquals(setOf("x", "y"), DropsState.hiddenDrops(inv, setOf("u")))

        // Linked since: it shows again.
        val nowLinked = DropsInventory(listOf(unlinked.copy(accountLinked = true)))
        assertEquals(listOf("u"), DropsState.hide(nowLinked, setOf("u")).inProgress.map { it.id })
        assertTrue(DropsState.hiddenDrops(nowLinked, setOf("u")).isEmpty())
    }
}

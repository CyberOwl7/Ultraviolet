package app.ultraviolet.ui.part

import app.ultraviolet.twitch.publicapi.CommunityGoal
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.twitch.publicapi.ViewerBet
import app.ultraviolet.twitch.publicapi.ViewerPart
import app.ultraviolet.twitch.publicapi.ViewerPoll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartRulesTest {
    private val goal = CommunityGoal("g", "Chair", "", needed = 1000, given = 100, perViewer = null, givenByViewer = 0, color = "", imageUrl = null)

    @Test
    fun pointsPutInAddUpAndLeaveTheBalance() {
        val once = PartRules.predicted(ViewerPart(balance = 1000), "e", "o", 300)
        val twice = PartRules.predicted(once, "e", "o", 200)
        assertEquals(ViewerBet("o", 500), twice.bets["e"])
        assertEquals(500L, twice.balance)
        assertEquals(0L, PartRules.predicted(ViewerPart(balance = 5), "e", "o", 10).balance)
    }

    @Test
    fun anAnswerFromAMomentAgoDoesNotTakePointsBack() {
        val known = PartRules.predicted(ViewerPart(balance = 1000, bets = mapOf("e" to ViewerBet("o", 100))), "e", "o", 300)
        val late = ViewerPart(balance = 1000, bets = mapOf("e" to ViewerBet("o", 100)))
        assertEquals(400L, PartRules.merge(known, late).bets["e"]?.points)
        assertEquals(400L, PartRules.merge(known, ViewerPart()).bets["e"]?.points) // not listed any more: kept for its result
        val result = ViewerPart(bets = mapOf("e" to ViewerBet("o", 400, "WIN", 900)))
        assertEquals(ViewerBet("o", 400, "WIN", 900), PartRules.merge(known, result).bets["e"])
    }

    @Test
    fun votesCountPerPoll() {
        val start = ViewerPart(balance = 1000, poll = ViewerPoll("p", extraVoteCost = 200))
        val free = PartRules.voted(start, "p", "a", 0)
        val paid = PartRules.voted(free, "p", "a", 200)
        assertEquals(ViewerPoll("p", mapOf("a" to 2), 200), paid.poll)
        assertEquals(800L, paid.balance)
        // Twitch's list from before the last vote, then one of the next poll.
        assertEquals(2, PartRules.merge(paid, free).poll!!.votes["a"])
        assertFalse(PartRules.merge(paid, ViewerPart(poll = ViewerPoll("p2"))).poll!!.voted)
        assertFalse(PartRules.pollOf(paid, "other").voted)
    }

    @Test
    fun aGoalMovesWithWhatWasGiven() {
        val p = PartRules.gave(ViewerPart(balance = 500, goals = listOf(goal, goal.copy(id = "h"))), "g", 50)
        assertEquals(listOf(150L to 50L, 100L to 0L), p.goals.map { it.given to it.givenByViewer })
        assertEquals(450L, p.balance)
    }

    @Test
    fun onlyAFinalNoStartsANewRequest() {
        assertTrue(isRefusal(TakePartResult.Refused("NOT_ENOUGH_POINTS")))
        assertFalse(isRefusal(TakePartResult.Refused("TRANSACTION_IN_PROGRESS")))
        assertFalse(isRefusal(TakePartResult.Failed("SocketTimeoutException")))
        assertTrue(needsPage(TakePartResult.Refused("MUST_ACCEPT_TOS")))
        assertTrue(needsPage(TakePartResult.IntegrityRequired))
        assertFalse(needsPage(TakePartResult.Refused("EVENT_NOT_ACTIVE")))
    }
}

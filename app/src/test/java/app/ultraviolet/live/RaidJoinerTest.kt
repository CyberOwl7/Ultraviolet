package app.ultraviolet.live

import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.publicapi.TakePartResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RaidJoinerTest {
    private fun raid(id: String, source: String = "7") = Raid(id, source, "8", "target", "Target", "", 10, null, null)

    @Test
    fun joinsEachRaidOnce() = runTest {
        val asked = mutableListOf<String>()
        val joiner = RaidJoiner(this, myId = { "42" }, join = { asked += it; TakePartResult.Done }, leave = { TakePartResult.Done })
        repeat(3) { joiner.goAlong(raid("r1")) }
        joiner.goAlong(raid("r2"))
        runCurrent()
        assertEquals(listOf("r1", "r2"), asked)
    }

    @Test
    fun notTheirOwnRaidAndNotSignedOut() = runTest {
        val asked = mutableListOf<String>()
        RaidJoiner(this, myId = { "7" }, join = { asked += it; TakePartResult.Done }, leave = { TakePartResult.Done }).goAlong(raid("r1"))
        RaidJoiner(this, myId = { null }, join = { asked += it; TakePartResult.Done }, leave = { TakePartResult.Done }).goAlong(raid("r1"))
        advanceUntilIdle()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun triesOnceMoreAfterALostAnswerOnly() = runTest {
        var tries = 0
        RaidJoiner(this, myId = { "42" }, join = { tries++; TakePartResult.Failed("timeout") }, leave = { TakePartResult.Done }).goAlong(raid("r1"))
        advanceUntilIdle()
        assertEquals(2, tries)
        tries = 0
        RaidJoiner(this, myId = { "42" }, join = { tries++; TakePartResult.IntegrityRequired }, leave = { TakePartResult.Done }).goAlong(raid("r1"))
        advanceUntilIdle()
        assertEquals(1, tries)
    }

    @Test
    fun leavesOnlyWhatItJoined() = runTest {
        val left = mutableListOf<String>()
        val joiner = RaidJoiner(this, myId = { "42" }, join = { TakePartResult.Done }, leave = { left += it; TakePartResult.Done })
        joiner.stayBehind(raid("r1"))
        joiner.goAlong(raid("r2"))
        joiner.stayBehind(raid("r2"))
        advanceUntilIdle()
        assertEquals(listOf("r2"), left)
    }
}

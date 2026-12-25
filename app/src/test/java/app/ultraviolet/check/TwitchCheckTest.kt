package app.ultraviolet.check

import app.ultraviolet.check.CheckResult.State
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.check.AccountChange
import app.ultraviolet.twitch.check.Trouble
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwitchCheckTest {
    private fun runs(check: suspend (CheckItem) -> CheckResult) = CheckRuns {
        object : CheckRun {
            override suspend fun check(item: CheckItem) = check(item)
        }
    }

    @Test
    fun `every item gets a result, whatever goes wrong`() = runTest {
        val check = TwitchCheck(
            runs { item ->
                when (item) {
                    CheckItem.Points -> throw CheckFailure(Trouble(Trouble.Kind.Integrity, "failed integrity check"))
                    CheckItem.Bits -> throw IllegalStateException("odd")
                    CheckItem.Drops -> throw TwitchApiException(503, "down")
                    // Never answers; and one whose own timeout ends a request inside it.
                    CheckItem.Live -> awaitCancellation()
                    CheckItem.Whispers -> withTimeout(10) { awaitCancellation() }
                    else -> CheckResult.works()
                }
            },
            this,
        )
        assertTrue(check.results.value.isEmpty())
        check.start()
        advanceUntilIdle()
        val results = check.results.value
        assertEquals(CheckItem.entries.toSet(), results.keys)
        assertTrue(results.values.all { it.state.done })
        assertEquals(Trouble.Kind.Integrity, results.getValue(CheckItem.Points).kind)
        assertEquals("failed integrity check", results.getValue(CheckItem.Points).words)
        assertEquals(Trouble.Kind.Changed, results.getValue(CheckItem.Bits).kind)
        assertEquals(Trouble.Kind.TwitchDown, results.getValue(CheckItem.Drops).kind)
        assertEquals(CheckResult.TimedOut, results.getValue(CheckItem.Live))
        assertEquals(CheckResult.TimedOut, results.getValue(CheckItem.Whispers))
        assertEquals(State.Works, results.getValue(CheckItem.Follow).state)
    }

    @Test
    fun `the logins come first, and a second tap doesn't start another`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val asked = mutableListOf<CheckItem>()
        val check = TwitchCheck(runs { item -> asked += item; if (item == CheckItem.WebLogin) gate.await(); CheckResult.works() }, this)
        check.start()
        runCurrent()
        check.start()
        runCurrent()
        assertEquals(CheckItem.FIRST, asked)
        assertEquals(State.Running, check.results.value.getValue(CheckItem.WebLogin).state)
        assertEquals(State.Waiting, check.results.value.getValue(CheckItem.Points).state)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(CheckItem.entries.size, asked.size)
        check.start()
        advanceUntilIdle()
        assertEquals(CheckItem.entries.size * 2, asked.size)
    }

    @Test
    fun `the log says how it went but not what Twitch said`() = runTest {
        DebugLog.clear()
        TwitchCheck(runs { if (it == CheckItem.Points) throw CheckFailure(Trouble(Trouble.Kind.Changed, "someone's channel")) else CheckResult.works() }, this).start()
        advanceUntilIdle()
        val lines = DebugLog.entries().filter { it.tag == "check" }.map { it.message }
        assertTrue(lines.toString(), "Points: Fails (Changed)" in lines)
        assertFalse(lines.any { "someone" in it })
    }

    @Test
    fun `every change the app can make has a row`() {
        assertEquals(AccountChange.entries.toSet(), CheckItem.entries.mapNotNull { it.change }.toSet())
        assertTrue(CheckItem.entries.filter { it.change != null }.all { it.group == CheckGroup.Changes && it.needs == CheckNeeds.WebLogin })
        assertTrue(CheckItem.entries.all { (it.use == null) == (it.change != null) })
    }
}

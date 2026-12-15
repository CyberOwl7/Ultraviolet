package app.ultraviolet.twitch

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SharedLookupTest {
    private var now = 0L

    @Test fun `callers at the same time share one lookup`() = runTest {
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val lookup = SharedLookup<String, String>(CoroutineScope(coroutineContext + SupervisorJob()), ttlMs = 1_000, clock = { now }) {
            calls++
            gate.await()
            "user:$it"
        }
        val answers = List(3) { async { lookup.get("a") } }
        yield()
        gate.complete(Unit)
        assertEquals(listOf("user:a", "user:a", "user:a"), answers.awaitAll())
        assertEquals(1, calls)
    }

    @Test fun `an answer is kept for the ttl, then asked again`() = runTest {
        var calls = 0
        val lookup = SharedLookup<String, Int>(CoroutineScope(coroutineContext + SupervisorJob()), ttlMs = 1_000, clock = { now }) { ++calls }
        assertEquals(1, lookup.get("a"))
        now = 999
        assertEquals(1, lookup.get("a"))
        assertEquals(2, lookup.get("b"))
        now = 1_000
        assertEquals(3, lookup.get("a"))
    }

    @Test fun `a failure isn't kept`() = runTest {
        var calls = 0
        val lookup = SharedLookup<String, Int>(CoroutineScope(coroutineContext + SupervisorJob()), ttlMs = 1_000, clock = { now }) {
            if (++calls == 1) throw IOException("offline") else calls
        }
        val first = runCatching { lookup.get("a") }.exceptionOrNull()
        assertTrue(first is IOException)
        assertEquals(2, lookup.get("a"))
    }
}

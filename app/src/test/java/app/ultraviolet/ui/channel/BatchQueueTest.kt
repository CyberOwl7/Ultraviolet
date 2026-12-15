package app.ultraviolet.ui.channel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BatchQueueTest {
    @Test fun `a burst lands in one flush, and an idle queue never flushes`() = runTest {
        val queue = BatchQueue<Int>()
        val flushed = mutableListOf<List<Int>>()
        backgroundScope.launch {
            queue.batches(100) { flushed += generateSequence { queue.poll() }.toList() }
        }
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(emptyList<List<Int>>(), flushed)

        queue.add(1)
        queue.add(2)
        advanceTimeBy(50)
        queue.add(3)
        advanceTimeBy(51)
        runCurrent()
        assertEquals(listOf(listOf(1, 2, 3)), flushed)

        queue.add(4)
        advanceTimeBy(101)
        runCurrent()
        assertEquals(listOf(listOf(1, 2, 3), listOf(4)), flushed)
    }
}

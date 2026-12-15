package app.ultraviolet.ui.channel

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Chat events from any thread, applied in batches. [batches] sleeps until something is [add]ed, waits [batches]'
 * period so a burst lands in one UI update, then flushes; an idle chat costs no wake-ups.
 */
class BatchQueue<T> {
    private val items = ConcurrentLinkedQueue<T>()
    private val arrived = Channel<Unit>(Channel.CONFLATED)

    fun add(item: T) {
        items.add(item)
        arrived.trySend(Unit)
    }

    fun isEmpty(): Boolean = items.isEmpty()

    fun poll(): T? = items.poll()

    /** Forever: once something arrives, wait [periodMs], then [flush] (which drains with [poll]). */
    suspend fun batches(periodMs: Long, flush: () -> Unit) {
        for (signal in arrived) {
            delay(periodMs)
            arrived.tryReceive() // what arrived while waiting is in this flush; don't wake again just for it
            flush()
        }
    }
}

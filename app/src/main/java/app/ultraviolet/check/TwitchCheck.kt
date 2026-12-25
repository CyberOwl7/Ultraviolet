package app.ultraviolet.check

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.check.Trouble
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Asks Twitch for one [CheckItem] after the other; made anew for each check. */
interface CheckRun {
    /** Throws a [CheckFailure], or anything else, when it doesn't work. */
    suspend fun check(item: CheckItem): CheckResult
}

fun interface CheckRuns {
    fun begin(): CheckRun
}

/**
 * Settings › Twitch check: tries everything the app needs from Twitch and keeps what came out, also while the page is
 * closed. Nothing on the account changes ([TwitchRequests]).
 */
@Singleton
class TwitchCheck @Inject constructor(private val runs: CheckRuns, @AppScope private val scope: CoroutineScope) {
    private val _results = MutableStateFlow<Map<CheckItem, CheckResult>>(emptyMap())
    /** Empty before the first check, then every item. */
    val results: StateFlow<Map<CheckItem, CheckResult>> = _results.asStateFlow()

    private val running = AtomicBoolean(false)

    /** Does nothing while one is running. */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        _results.value = CheckItem.entries.associateWith { CheckResult.Waiting }
        scope.launch {
            try {
                val run = runs.begin()
                CheckItem.FIRST.forEach { perform(run, it) }
                val gate = Semaphore(AT_ONCE)
                coroutineScope {
                    (CheckItem.entries - CheckItem.FIRST.toSet()).forEach { item -> launch { gate.withPermit { perform(run, item) } } }
                }
            } finally {
                running.set(false)
            }
        }
    }

    private suspend fun perform(run: CheckRun, item: CheckItem) {
        _results.update { it + (item to CheckResult.Running) }
        val result = try {
            withTimeoutOrNull(item.seconds * 1000L) { run.check(item) } ?: CheckResult.TimedOut
        } catch (e: CheckFailure) {
            CheckResult.fails(e.trouble)
        } catch (e: CancellationException) {
            // A timeout further down ends that request, not the check.
            currentCoroutineContext().ensureActive()
            CheckResult.TimedOut
        } catch (e: Exception) {
            CheckResult.fails(Trouble.of(e))
        }
        _results.update { it + (item to result) }
        // Only how it went: what Twitch said can name a channel, and goes no further than the page.
        val line = "${item.name}: ${result.state}" + (result.kind?.let { " ($it)" } ?: "")
        if (result.state.problem) DebugLog.warn("check", line) else DebugLog.log("check", line)
    }

    private companion object {
        /** Enough to be done in half a minute, few enough not to be taken for an attack or to slow a stream down. */
        const val AT_ONCE = 4
    }
}

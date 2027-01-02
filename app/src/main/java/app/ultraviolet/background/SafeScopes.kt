package app.ultraviolet.background

import app.ultraviolet.debug.DebugLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * For the app's coroutine scopes: an exception nothing caught in one of their jobs (a setting that couldn't be written
 * because the phone is full, an answer nobody expected) ends only that job and goes to the debug log. Without it, it
 * would reach the thread and close the app.
 */
val keepRunning = CoroutineExceptionHandler { _, e ->
    if (e !is Exception) throw e // out of memory and the like: still a crash, with its report
    DebugLog.error("app", "Background task failed", e)
}

/** A scope whose jobs fail on their own ([keepRunning]). */
fun safeScope(dispatcher: CoroutineDispatcher): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher + keepRunning)

/** The `viewModelScope` of every view model: `class XViewModel(…) : ViewModel(screenScope())`. */
fun screenScope(): CoroutineScope = safeScope(Dispatchers.Main.immediate)

private val outliving by lazy { safeScope(Dispatchers.Main.immediate) }

/**
 * Starts [block] and sees it through even when the screen or service that asked for it is closing, which ends their own
 * scopes: the last text typed in Settings, a note that something failed.
 */
fun launchToEnd(block: suspend CoroutineScope.() -> Unit): Job = outliving.launch(block = block)

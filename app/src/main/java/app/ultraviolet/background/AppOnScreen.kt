package app.ultraviolet.background

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner

/** Whether any of the app's screens shows now (picture-in-picture included); false while it only runs in the background. */
fun appOnScreen(): Boolean = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

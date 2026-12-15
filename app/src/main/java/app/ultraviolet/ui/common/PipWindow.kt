package app.ultraviolet.ui.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the app shows only its picture-in-picture window (set by MainActivity), for what lives outside the UI:
 * the process counts as started in PiP, yet chat and the app's screens are out of sight (chat/MentionAlerts).
 */
object PipWindow {
    private val _shown = MutableStateFlow(false)
    val shown: StateFlow<Boolean> = _shown.asStateFlow()

    fun set(inPip: Boolean) {
        _shown.value = inPip
    }
}

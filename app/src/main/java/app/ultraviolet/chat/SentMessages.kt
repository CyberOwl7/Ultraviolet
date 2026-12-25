package app.ultraviolet.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the user sent to any chat lately, newest first, to put back into the chat box. In memory only: gone once the
 * app is closed or the user logs out.
 */
@Singleton
class SentMessages @Inject constructor() {
    private val _texts = MutableStateFlow<List<String>>(emptyList())
    val texts: StateFlow<List<String>> = _texts.asStateFlow()

    fun add(text: String) {
        val sent = text.trim().ifEmpty { return }
        _texts.update { (listOf(sent) + (it - sent)).take(MAX) }
    }

    fun clear() {
        _texts.value = emptyList()
    }

    companion object {
        const val MAX = 20

        /**
         * With a keyboard's up ([older]) and down keys: what to put in the box in place of [current], from [sent]. Null: the
         * key does what it always does (there is a message of the user's own in the box, or nothing further that way).
         */
        fun step(sent: List<String>, current: String, older: Boolean): String? {
            val at = if (current.isBlank()) -1 else sent.indexOf(current).also { if (it < 0) return null }
            val to = if (older) at + 1 else at - 1
            return if (to == -1) "" else sent.getOrNull(to)
        }
    }
}

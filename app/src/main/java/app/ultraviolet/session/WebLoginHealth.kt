package app.ultraviolet.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether Twitch last called the twitch.tv web login expired when a stream was asked for with it
 * (`LoginRefusal.Expired`). In memory only: the next stream asked for with an accepted login clears it, and so does
 * logging in again or out ([WebLoginStore]). Settings shows it on the twitch.tv login card.
 */
object WebLoginHealth {
    private val _expired = MutableStateFlow(false)
    val expired: StateFlow<Boolean> = _expired.asStateFlow()

    fun report(expired: Boolean) {
        _expired.value = expired
    }
}

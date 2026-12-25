package app.ultraviolet.ui.part

import javax.inject.Inject
import javax.inject.Singleton

/**
 * The requests that spend points and have no answer from Twitch yet, or lost it. Sent again from a dialog opened anew
 * (with an ID of its own), they go out under the ID they had, which Twitch doesn't charge twice. For the whole app: the
 * channel may be left and opened again in between.
 */
@Singleton
class UnansweredRequests @Inject constructor() {
    /** What a request is for (with its points) -> the ID it was sent under. */
    private val open = HashMap<String, String>()
    /** A dialog's own ID -> the one its request went out under: a dialog still up after the answer sends the same again. */
    private val sent = HashMap<String, String>()

    /** The ID to send the request [key] under, for a dialog that has [id]. */
    @Synchronized
    fun idFor(key: String, id: String): String = sent.getOrPut(id) { open.getOrPut(key) { id } }

    /** Twitch took the request [key] or refused it for good: the next one like it is a new one. */
    @Synchronized
    fun answered(key: String) {
        open.remove(key)
    }
}

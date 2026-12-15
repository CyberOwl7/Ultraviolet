package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.IntegrityToken
import app.ultraviolet.twitch.playback.IntegrityGrab

/** Hands out [grabbed] tokens in order and records each grab (channel, signed in). */
class FakeIntegrityGrab(
    private val cached: IntegrityToken? = null,
    vararg grabbed: IntegrityToken?,
    override val enabled: Boolean = true,
) : IntegrityGrab {
    private val next = ArrayDeque(grabbed.toList())
    val grabs = mutableListOf<Pair<String?, Boolean>>()
    override fun cached(signedIn: Boolean) = cached
    override suspend fun grab(channel: String?, signedIn: Boolean): IntegrityToken? {
        grabs += channel to signedIn
        return next.removeFirstOrNull()
    }
}

fun integrityToken(name: String) = IntegrityToken(name, "pageclient", "pagedevice", "PageAgent/1", null)

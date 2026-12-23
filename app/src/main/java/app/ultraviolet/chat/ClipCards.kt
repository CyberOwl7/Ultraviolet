package app.ultraviolet.chat

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.live.LiveExtrasPrefs
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.gql.ClipGql
import app.ultraviolet.twitch.gql.ClipInfo
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getClips
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/** A clip card's data as far as it's known. */
sealed interface ClipCard {
    data object Loading : ClipCard
    data class Found(val info: ClipInfo) : ClipCard
    /** Twitch doesn't know the clip (deleted, mistyped). */
    data object Missing : ClipCard
    /** Couldn't ask (network); asked again after a while. */
    data class Failed(val atMillis: Long) : ClipCard
}

/**
 * Clip details for the cards under chat messages with a clip link (Settings › Chat › Clip previews), app-wide and
 * cached (the same clip is often linked many times). Helix `GET /clips?id=` with the user's login; Twitch's website
 * GraphQL `clip(slug:)` for guests or when Helix fails (core `ClipGql`). Nothing is fetched while the setting is off:
 * the cards ask through [request] only when shown.
 */
@Singleton
class ClipCards @Inject constructor(
    http: OkHttpClient,
    private val helix: HelixClient,
    private val session: SessionStore,
    prefs: LiveExtrasPrefs,
) {
    private val gql = ClipGql(http)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _cards = MutableStateFlow<Map<String, ClipCard>>(emptyMap())
    /** Slug -> card, the most recently asked last (at most [MAX] kept). */
    val cards: StateFlow<Map<String, ClipCard>> = _cards.asStateFlow()

    val enabled: Flow<Boolean> = prefs.clipPreviews

    /** Looks [slug] up unless it's known (or being looked up); failures are asked again after [RETRY_MS]. */
    fun request(slug: String) {
        val now = System.currentTimeMillis()
        var start = false
        _cards.update { all ->
            when (val c = all[slug]) {
                null -> { start = true; trim(all + (slug to ClipCard.Loading)) }
                is ClipCard.Failed -> if (now - c.atMillis > RETRY_MS) { start = true; all + (slug to ClipCard.Loading) } else all
                else -> all
            }
        }
        if (start) scope.launch {
            // Before the update, which runs again when another card changed meanwhile.
            val card = fetch(slug)
            _cards.update { it + (slug to card) }
        }
    }

    private suspend fun fetch(slug: String): ClipCard {
        if (session.account != null) {
            catching {
                return helix.getClips(listOf(slug)).firstOrNull()?.let { ClipCard.Found(ClipInfo.of(it)) } ?: ClipCard.Missing
            }.orElse { e ->
                DebugLog.warn(TAG, "Clip lookup on Helix failed (${e.javaClass.simpleName}); asking the website API")
            }
        }
        return catching {
            gql.clip(slug)?.let { ClipCard.Found(it) } ?: ClipCard.Missing
        }.orElse { e ->
            DebugLog.warn(TAG, "Clip lookup failed: ${e.javaClass.simpleName}")
            ClipCard.Failed(System.currentTimeMillis())
        }
    }

    private fun trim(all: Map<String, ClipCard>): Map<String, ClipCard> =
        if (all.size <= MAX) all else all.entries.drop(all.size - MAX).associate { it.toPair() }

    private companion object {
        const val TAG = "clips"
        const val MAX = 300
        const val RETRY_MS = 2 * 60_000L
    }
}

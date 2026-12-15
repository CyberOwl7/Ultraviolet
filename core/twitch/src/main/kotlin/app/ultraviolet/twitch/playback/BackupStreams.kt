package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * An ad-free copy of a stream: [variant] of the stream as Twitch serves it to [player]. [masterPlaylistUrl] plays
 * the whole copy (all qualities) when its segments can't be slotted into the main stream.
 */
data class Backup(val login: String, val player: PlayerIdentity, val variant: Variant, val masterPlaylistUrl: String)

/** A backup's live segments right now, and whether Twitch has started to signal ads in it too. */
data class BackupSegments(val live: List<LiveSegment>, val hasAds: Boolean)

/**
 * Finds an ad-free copy of a live stream for the duration of an ad break. Twitch decides about ads partly by which
 * player asks, so the same stream requested as another player (see [PlaybackResolver.BACKUP_PLAYERS]) often comes
 * without the break; its segments then fill the ad slots of the stream being watched (AdFilter's `replace`).
 * Best effort: when every player gets the ads too, there is no backup and the break is skipped by pausing.
 *
 * Each player's copy (its access token and master playlist) is kept for [TOKEN_TTL_MS] and reused across breaks,
 * as `vaft` does: during a break, a search costs one media playlist request per player instead of three requests.
 * [prepare] fetches the likeliest one when a stream starts, so a pre-roll finds it ready.
 */
class BackupStreams(
    private val resolver: PlaybackResolver,
    private val http: OkHttpClient,
    private val candidates: List<PlayerIdentity> = PlaybackResolver.BACKUP_PLAYERS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The player that worked last time, tried first next time. */
    @Volatile
    var preferred: PlayerIdentity? = null
        private set

    private class Cached(val playback: LivePlayback, val at: Long)
    private val cache = ConcurrentHashMap<Pair<String, PlayerIdentity>, Cached>()

    /**
     * Resolves the likeliest backup of [login] ahead of time (best effort, quietly). Called again while the stream
     * plays (AdBlocker keeps it warm): a copy that would expire within [REFRESH_AHEAD_MS] is fetched again now, so
     * a break at any moment finds a valid token instead of waiting for GQL and usher first.
     */
    suspend fun prepare(login: String) {
        val player = preferred ?: candidates.firstOrNull() ?: return
        catching {
            playback(login.lowercase(), player, fresh = false, maxAgeMs = TOKEN_TTL_MS - REFRESH_AHEAD_MS)
        }.orElse { _ ->
            // Tried again when a break needs it.
        }
    }

    /**
     * The first candidate (not [exclude]) whose copy of [login] has no ads right now in [target]'s own quality
     * (the full quality kept through the break); failing that, the clean copy closest to it (highest first). A copy
     * that is ad-free but already announces ads is only taken if no other is clean.
     */
    suspend fun find(login: String, target: Variant?, exclude: PlayerIdentity? = null): Backup? {
        val name = login.lowercase()
        val order = (listOfNotNull(preferred) + candidates.filter { it != preferred }).filter { it != exclude }
        var lower: Backup? = null
        var announcing: Backup? = null
        for (player in order) {
            // Real time, also under a test scheduler: one slow player mustn't hold up the others for long.
            val found = withContext(Dispatchers.IO) { withTimeoutOrNull(CANDIDATE_TIMEOUT_MS) { tryPlayer(name, player, target) } }
                ?: continue
            val (backup, announces) = found
            val fullQuality = target == null || MasterPlaylist.sameRendition(backup.variant, target)
            when {
                !announces && fullQuality -> {
                    preferred = player
                    return backup
                }
                !announces -> if (lower == null || backup.variant.height > lower.variant.height) lower = backup
                announcing == null -> announcing = backup
            }
        }
        val pick = lower ?: announcing
        pick?.let { preferred = it.player }
        return pick
    }

    /**
     * [backup] in the quality closest to [target]: another variant of the same player's copy, for when the main
     * stream's quality changes during a break (`vaft` picks the backup's quality per request). Costs nothing while
     * that copy's master playlist is kept; [backup] itself when it already fits or the copy can't be had now.
     */
    suspend fun inQuality(backup: Backup, target: Variant?): Backup {
        val playback = catching {
            playback(backup.login, backup.player, fresh = false)
        }.orElse { _ ->
            return backup
        }
        val variant = MasterPlaylist.closest(playback.variants, target) ?: return backup
        return if (variant.uri == backup.variant.uri) backup
        else backup.copy(variant = variant, masterPlaylistUrl = playback.masterPlaylistUrl)
    }

    /** [player]'s copy if it has no ad segments, and whether it announces ads; refetched once if the kept one fails. */
    private suspend fun tryPlayer(login: String, player: PlayerIdentity, target: Variant?): Pair<Backup, Boolean>? {
        for (fresh in listOf(false, true)) {
            catching {
                val playback = playback(login, player, fresh)
                val variant = MasterPlaylist.closest(playback.variants, target) ?: return null
                val text = fetch(variant.uri)
                val scan = AdFilter.filter(text, remove = false)
                if (!scan.isAdBreak && scan.liveSegments > 0) {
                    return Backup(login, player, variant, playback.masterPlaylistUrl) to AdFilter.adUpcomingOrOngoing(text)
                }
                // Ads in a kept copy: a fresh token may come without them (vaft does the same).
                if (fresh) return null
                cache.remove(login to player)
            }.orElse { _ ->
                // Expired, refused or offline: once more with a fresh token, then the next player.
                cache.remove(login to player)
                if (fresh) return null
            }
        }
        return null
    }

    private suspend fun playback(login: String, player: PlayerIdentity, fresh: Boolean, maxAgeMs: Long = TOKEN_TTL_MS): LivePlayback {
        val key = login to player
        val now = clock()
        // Copies of other channels (or long expired ones) aren't needed any more: don't keep them across channels.
        cache.entries.removeIf { (k, v) -> now - v.at >= TOKEN_TTL_MS || (k.first != login && now - v.at >= OTHER_CHANNEL_KEEP_MS) }
        val kept = cache[key]
        if (!fresh && kept != null && now - kept.at < maxAgeMs) return kept.playback
        return resolver.live(login, player = player).also { cache[key] = Cached(it, clock()) }
    }

    /** Forgets every kept copy except [login]'s (a new channel started). */
    fun forgetOthers(login: String) {
        val name = login.lowercase()
        cache.keys.removeIf { it.first != name }
    }

    /** How many players' copies are kept (for tests). */
    internal val cachedCount: Int get() = cache.size

    /** The backup's current live segments, and whether it has ads now as well (then look for another). */
    suspend fun segments(backup: Backup): BackupSegments {
        val text = fetch(backup.variant.uri)
        return BackupSegments(
            AdFilter.liveSegments(text, backup.variant.uri),
            hasAds = AdFilter.filter(text, remove = false).isAdBreak,
        )
    }

    private suspend fun fetch(url: String): String {
        val response = http.newCall(Request.Builder().url(url).build()).await()
        return response.use {
            if (!it.isSuccessful) throw TwitchApiException(it.code, "Backup playlist request failed")
            it.body.string()
        }
    }

    companion object {
        /** How long a player's copy is reused before its token is fetched again. */
        const val TOKEN_TTL_MS = 8 * 60_000L
        const val CANDIDATE_TIMEOUT_MS = 4_000L
        /** [prepare] renews a kept copy this long before it would expire. */
        const val REFRESH_AHEAD_MS = 3 * 60_000L
        /** How often AdBlocker calls [prepare] while a stream plays: always inside the refresh window above. */
        const val KEEP_WARM_MS = 2 * 60_000L
        /** Another channel's copies are dropped after this (switching back and forth quickly keeps them). */
        const val OTHER_CHANNEL_KEEP_MS = 2 * 60_000L
    }
}

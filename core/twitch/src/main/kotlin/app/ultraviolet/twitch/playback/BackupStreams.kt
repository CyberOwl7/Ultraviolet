package app.ultraviolet.twitch.playback

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.text
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * An ad-free copy of a stream: [variant] of the stream as Twitch serves it to [player]. [masterPlaylistUrl] plays
 * the whole copy (all qualities) when its segments can't be slotted into the main stream; its text,
 * [masterPlaylist], is what the player has to be given for it: loading that URL again makes Twitch start a new
 * session, with ads of its own.
 */
data class Backup(
    val login: String,
    val player: PlayerIdentity,
    val variant: Variant,
    val masterPlaylistUrl: String,
    val masterPlaylist: String = "",
)

/** A backup's live end right now ([ads]: it ends in ads too; [adsSoon]: Twitch has announced some in it). */
data class BackupSegments(val window: CopyWindow, val ads: Boolean, val adsSoon: Boolean)

/**
 * Finds an ad-free copy of a live stream for the duration of an ad break. Twitch decides about ads partly by which
 * player asks, so the same stream requested as another player (see [PlaybackResolver.backupPlayers]) often comes
 * without the break; its segments then play in place of the ads (AdSplicer).
 * Best effort: when every player gets the ads too, there is no backup.
 *
 * Each player's copy is a session at Twitch, and those are kept: a new one starts with ads of its own when it is asked
 * for during a break, while one that has been read since before usually plays through it. So the likeliest ones are
 * fetched when a stream starts and read now and then ([prepare]); in a break that costs one playlist request per
 * player, not three. A session with ads is read again later (its ads end); only one that keeps having
 * them ([RENEW_AFTER_ADS_MS]) or no longer answers is replaced.
 */
class BackupStreams(
    private val resolver: PlaybackResolver,
    private val http: OkHttpClient,
    /** The players to try, likeliest first, for ads at the start of a stream or later ones. */
    private val candidates: (streamStart: Boolean) -> List<PlayerIdentity> =
        { streamStart -> PlaybackResolver.backupPlayers(resolver.hasLogin, streamStart) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The player that worked last time, tried first next time. */
    @Volatile
    var preferred: PlayerIdentity? = null
        private set

    private class Session(val playback: LivePlayback, val at: Long) {
        /** Since when each read of it found ads; null after one that didn't. */
        @Volatile var adsSince: Long? = null
    }

    private val sessions = ConcurrentHashMap<Pair<String, PlayerIdentity>, Session>()

    /**
     * Gets the likeliest copies of [login] ready ahead of time (best effort, quietly). Called again while the stream
     * plays (AdBlocker, every [KEEP_WARM_MS]), it reads them, which keeps their sessions going.
     */
    suspend fun prepare(login: String): Unit = withContext(Dispatchers.IO) {
        for (player in (listOfNotNull(preferred) + candidates(false)).distinct().take(KEPT_READY)) launch {
            catching {
                withTimeoutOrNull(CANDIDATE_TIMEOUT_MS) { tryPlayer(login.lowercase(), player, target = null) }
            }.orElse { _ ->
                // Tried again when a break needs it.
                null
            }
        }
    }

    /**
     * A copy of [login] (not [exclude]'s) that has no ads right now, in [target]'s own quality (the full quality kept
     * through the break); failing that, the clean copy closest to it (highest first). A copy that is ad-free but
     * already announces ads is only taken if no other is clean. [streamStart]: the ads are the ones the stream
     * started with.
     *
     * Up to [AT_ONCE] players are asked at the same time, the likelier ones a moment earlier; the next ones only if
     * none of them has a clean copy. A break isn't kept waiting for a better quality than what is there: once there is a
     * clean copy, the others of its group get [BETTER_QUALITY_WAIT_MS].
     */
    // Real time, also under a test scheduler: one slow player mustn't hold up the others for long.
    suspend fun find(login: String, target: Variant?, exclude: PlayerIdentity? = null, streamStart: Boolean = false): Backup? = withContext(Dispatchers.IO) {
        val name = login.lowercase()
        val order = (listOfNotNull(preferred) + candidates(streamStart)).distinct().filter { it != exclude }
        var lower: Backup? = null
        var announcing: Backup? = null
        for (group in order.chunked(AT_ONCE)) {
            val answers = Channel<Pair<Backup, Boolean>?>(Channel.UNLIMITED)
            group.forEachIndexed { i, player ->
                launch {
                    delay(i * HEAD_START_MS)
                    answers.send(withTimeoutOrNull(CANDIDATE_TIMEOUT_MS) { tryPlayer(name, player, target) })
                }
            }
            for (i in group.indices) {
                val answer = if (lower == null) answers.receive() else withTimeoutOrNull(BETTER_QUALITY_WAIT_MS) { answers.receive() } ?: continue
                val (backup, announces) = answer ?: continue
                val fullQuality = target == null || MasterPlaylist.sameRendition(backup.variant, target)
                when {
                    !announces && fullQuality -> {
                        coroutineContext.cancelChildren()
                        preferred = backup.player
                        return@withContext backup
                    }
                    !announces -> if (lower.let { it == null || backup.variant.height > it.variant.height }) lower = backup
                    announcing == null -> announcing = backup
                }
            }
            coroutineContext.cancelChildren()
            if (lower != null) break
        }
        (lower ?: announcing)?.also { preferred = it.player }
    }

    /**
     * [backup] in the quality closest to [target]: another variant of the same player's copy, for when the main
     * stream's quality changes during a break (`vaft` picks the backup's quality per request). Costs nothing;
     * [backup] itself when it already fits.
     */
    fun inQuality(backup: Backup, target: Variant?): Backup {
        val variants = MasterPlaylist.parse(backup.masterPlaylist, backup.masterPlaylistUrl)
        val variant = MasterPlaylist.closest(variants, target) ?: return backup
        return if (variant.uri == backup.variant.uri) backup else backup.copy(variant = variant)
    }

    /** [player]'s copy if it is ad-free now, and whether it announces ads; null if it has them or can't be had. */
    private suspend fun tryPlayer(login: String, player: PlayerIdentity, target: Variant?): Pair<Backup, Boolean>? {
        for (attempt in 1..2) {
            catching {
                val (session, kept) = session(login, player)
                val playback = session.playback
                val variant = MasterPlaylist.closest(playback.variants, target) ?: return null
                val scan = AdFilter.scan(fetch(variant.uri))
                val announces = scan.adAhead && scan.liveTail > 0
                if (scan.backToLive || announces) {
                    session.adsSince = null
                    return Backup(login, player, variant, playback.masterPlaylistUrl, playback.masterPlaylist) to announces
                }
                val now = clock()
                val since = session.adsSince ?: now.also { session.adsSince = it }
                if (!kept || now - since < RENEW_AFTER_ADS_MS) return null
                sessions.remove(login to player)
            }.orElse { _ ->
                // Expired, refused or offline: once more with a new session, then the next player.
                if (sessions.remove(login to player) == null) return null
            }
        }
        return null
    }

    /** The kept session, or a new one ([Pair.second] false). */
    private suspend fun session(login: String, player: PlayerIdentity): Pair<Session, Boolean> {
        val key = login to player
        val now = clock()
        // Copies of other channels (or very old ones) aren't needed any more: don't keep them across channels.
        sessions.entries.removeIf { (k, v) -> now - v.at >= SESSION_MAX_MS || (k.first != login && now - v.at >= OTHER_CHANNEL_KEEP_MS) }
        sessions[key]?.let { return it to true }
        return Session(resolver.live(login, player = player), clock()).also { sessions[key] = it } to false
    }

    /** Forgets every kept copy except [login]'s (a new channel started). */
    fun forgetOthers(login: String) {
        val name = login.lowercase()
        sessions.keys.removeIf { it.first != name }
    }

    /** How many players' copies are kept (for tests). */
    internal val cachedCount: Int get() = sessions.size

    /** The backup's current live end, and whether it has ads now as well (then look for another). */
    suspend fun segments(backup: Backup): BackupSegments = read(backup, fetch(backup.variant.uri))

    /** [segments] from the text of [backup]'s playlist. */
    fun read(backup: Backup, playlist: String): BackupSegments {
        val scan = AdFilter.scan(playlist)
        return BackupSegments(AdFilter.liveWindow(playlist, backup.variant.uri), ads = scan.isAdBreak && !scan.backToLive, adsSoon = scan.adAhead)
    }

    private suspend fun fetch(url: String): String = http.newCall(Request.Builder().url(url).build()).await {
        if (!it.isSuccessful) throw TwitchApiException(it.code, "Backup playlist request failed")
        it.body.text()
    }

    companion object {
        const val CANDIDATE_TIMEOUT_MS = 4_000L
        /** How many players' copies are kept ready while a stream plays. */
        const val KEPT_READY = 2
        /** How many players are asked at the same time for a copy, and how long the likelier one goes before the next. */
        const val AT_ONCE = 3
        const val HEAD_START_MS = 200L
        const val BETTER_QUALITY_WAIT_MS = 700L
        /** A session that has had ads on every read for this long is replaced: its own first ads take under a minute. */
        const val RENEW_AFTER_ADS_MS = 60_000L
        /** The playlists of a session answer for about an hour and a half; it is replaced before. */
        const val SESSION_MAX_MS = 60 * 60_000L
        /** How often AdBlocker calls [prepare] while a stream plays. A session unread for much longer starts with ads again. */
        const val KEEP_WARM_MS = 2 * 60_000L
        /** Another channel's copies are dropped after this (switching back and forth quickly keeps them). */
        const val OTHER_CHANNEL_KEEP_MS = 2 * 60_000L
    }
}

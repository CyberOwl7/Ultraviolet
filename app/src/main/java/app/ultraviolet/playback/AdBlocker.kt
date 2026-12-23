package app.ultraviolet.playback

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.AdFilter
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.AdScan
import app.ultraviolet.twitch.playback.Backup
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.LiveSegment
import app.ultraviolet.twitch.playback.MasterPlaylist
import app.ultraviolet.twitch.playback.PlayerIdentity
import app.ultraviolet.twitch.playback.Replacement
import app.ultraviolet.twitch.playback.Variant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

enum class AdBreakMode {
    /** Ads are blocked and nothing replaces them yet: the stream waits. */
    Paused,
    /** Ads are blocked and an ad-free backup copy of the stream fills the break. */
    Replaced,
    /** Ads play (Support mode, or blocking off). */
    Playing,
}

/** An ad break in the stream that is playing. */
data class AdBreak(val endsAtMillis: Long?, val rollType: String?, val mode: AdBreakMode, val backupQuality: String?) {
    val blocked: Boolean get() = mode != AdBreakMode.Playing
}

/**
 * Ad blocking for the one stream that plays. The visible channel screen sets the policy ([setPolicy]); the player
 * service runs every playlist through [process] (see PlaylistFilteringDataSource), restarts playback when asked on
 * [restarts] and switches streams when asked on [switches].
 *
 * During a blocked ad break, in this order (learned from TwitchAdSolutions' `vaft`):
 * 1. As soon as Twitch signals stitched ads, look for an ad-free backup copy of the stream (BackupStreams).
 * 2. Fill the ad slots in place with the backup's segments of the same moment: seamless, same segment numbers.
 *    When the newest slot has nothing yet (the backup copy runs a moment behind), its playlist is fetched again
 *    right then, so low-latency playback doesn't run dry; slots still empty at the tail don't count as a pause.
 * 3. If that doesn't line up (ad segments without times, or backup segments that are there but don't match twice
 *    in a row), switch the player to the backup copy outright and watch the main stream in the background; switch
 *    back when its ads end. The service does that seamlessly where it can (a second player, see StreamSwitcher),
 *    so for a few seconds both copies' playlists come through here: which copy a playlist belongs to goes by its
 *    URL ([copies]), not by which copy is "on". Should the backup copy get ads itself, another player's copy is
 *    looked for and switched to the same way.
 * 4. Ad slots nothing could fill are cut: the stream waits.
 * The backup is kept for a while after a break, in case another follows; the likeliest one is resolved as soon
 * as a stream starts (BackupStreams.prepare), so pre-rolls find it ready.
 * Pre-rolls: one ad segment per playlist refresh is downloaded (and thrown away), as `vaft` does, so Twitch
 * counts the pre-roll as delivered and moves on to the live stream.
 */
@Singleton
class AdBlocker @Inject constructor(private val backups: BackupStreams, private val http: OkHttpClient) {
    @Volatile var blocking: Boolean = false
        private set
    @Volatile private var useBackup: Boolean = true
    /**
     * Whether the player service can switch copies seamlessly (a second player; not on low-RAM phones). Then a
     * backup in another rendition than the main stream's plays outright instead of being spliced into its slots.
     */
    @Volatile var seamlessSwitching: Boolean = true
    @Volatile private var login: String? = null

    private val _adBreak = MutableStateFlow<AdBreak?>(null)
    val adBreak: StateFlow<AdBreak?> = _adBreak.asStateFlow()

    /** true = restart right away (the policy changed mid-break); false = restart only if the player got stuck. */
    private val _restarts = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    val restarts: SharedFlow<Boolean> = _restarts

    /** Master playlist URLs to switch the player to (the backup copy during a break, the main stream after it). */
    private val _switches = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val switches: SharedFlow<String> = _switches

    /** A break just ended (or playback went back to the main stream): time to check how far behind live it is. */
    private val _breakEnded = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val breakEnded: SharedFlow<Unit> = _breakEnded

    private val _adFree = MutableStateFlow<AdFreeReason?>(null)
    /**
     * Twitch serves this stream without ads to the user's twitch.tv login (subscription, Turbo): see StreamSource.
     * Nothing is prepared for ad breaks then; the filter still runs, so ads that turn up anyway are still handled.
     */
    val adFree: StateFlow<AdFreeReason?> = _adFree.asStateFlow()
    /** The channel [adFree] was last decided for; null until the stream's token is known. */
    @Volatile private var adFreeDecidedFor: String? = null
    @Volatile private var preparedFor: String? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val variants = ConcurrentHashMap<String, Variant>()          // media playlist URL -> its quality
    private val lastSequence = ConcurrentHashMap<String, Long>()         // media playlist URL -> sequence handed out
    private val backupSegments = ConcurrentSkipListMap<Long, Replacement>() // program date-time (ms) -> segment
    @Volatile private var currentVariant: Variant? = null
    @Volatile private var backup: Backup? = null
    @Volatile private var pausedThisBreak = false
    /** This break's first playlist already waited for the backup search ([awaitBackup]): don't hold up the rest. */
    @Volatile private var awaitedThisBreak = false
    private var backupJob: Job? = null
    @Volatile private var primaryMasterUrl: String? = null
    @Volatile private var primaryMediaUrl: String? = null
    /** The backup copy the player was switched to, while it plays it. */
    @Volatile private var switchedTo: Backup? = null
    /** Playlist URLs (master and qualities) of the backup copies switched to: which player's copy, and its quality. */
    private val copies = ConcurrentHashMap<String, CopyOf>()
    private class CopyOf(val player: PlayerIdentity, val quality: String?)
    // Set on the player's loading threads and on this scope's, cancelled from the main thread ([reset]).
    @Volatile private var otherCopyJob: Job? = null
    @Volatile private var lastOtherCopySearch = 0L
    @Volatile private var watchJob: Job? = null
    @Volatile private var misses = 0
    @Volatile private var lastBreakEnd = 0L
    private val requestedAds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun setPolicy(login: String, block: Boolean, useBackup: Boolean) {
        val changed = block != blocking || (block && useBackup != this.useBackup)
        val name = login.lowercase()
        if (name != this.login) {
            preparedFor = null
            backups.forgetOthers(name)
        }
        this.login = name
        this.useBackup = useBackup
        blocking = block
        maybePrepareBackup()
        if (!block || !useBackup) {
            stopPreparing()
            stopBackup()
            switchBack()
        }
        // Switching mid-break changes which segments the player sees: start over from the live edge.
        if (changed && _adBreak.value != null) {
            lastSequence.clear()
            _restarts.tryEmit(true)
        }
    }

    /**
     * The stream of [login] is ad-free for the user's account ([reason]), or not (null): decided from its access
     * token when it starts (StreamSource). Only then is a backup prepared for pre-rolls, and only when needed.
     */
    fun setAdFree(login: String, reason: AdFreeReason?) {
        val name = login.lowercase()
        adFreeDecidedFor = name
        _adFree.value = reason
        if (reason != null) stopPreparing()
        maybePrepareBackup()
    }

    private var prepareJob: Job? = null

    /**
     * Resolves the likeliest backup ahead of time when blocking needs it and ads are possible, and keeps its token
     * fresh while the stream plays (BackupStreams.KEEP_WARM_MS): a break, whenever it comes, then costs one
     * playlist request before the backup fills it, not a token and a master playlist first (the pause at a
     * break's start was mostly that wait).
     */
    @Synchronized
    private fun maybePrepareBackup() {
        val name = login ?: return
        if (!blocking || !useBackup || adFreeDecidedFor != name || _adFree.value != null || preparedFor == name) return
        preparedFor = name
        prepareJob?.cancel()
        prepareJob = scope.launch {
            backups.prepare(name)
            while (isActive) {
                delay(BackupStreams.KEEP_WARM_MS)
                // Only while the stream plays (its playlists keep coming): paused, stopped, gone offline or held
                // by the data saver, a token every few minutes is wasted. The first playlist after a pause renews
                // it at once instead ([process]).
                if (System.currentTimeMillis() - lastPlaylistAt < BackupStreams.KEEP_WARM_MS) backups.prepare(name)
            }
        }
    }

    /** When the player last loaded a playlist (0: not since this stream started). */
    @Volatile private var lastPlaylistAt = 0L

    /** A playlist came in: after a while without any (paused, stopped), the kept-warm backup token is renewed now. */
    private fun notePlaylist() {
        val now = System.currentTimeMillis()
        val idle = lastPlaylistAt != 0L && now - lastPlaylistAt >= BackupStreams.KEEP_WARM_MS
        lastPlaylistAt = now
        if (!idle) return
        val name = synchronized(this) { preparedFor.takeIf { prepareJob?.isActive == true } } ?: return
        scope.launch { backups.prepare(name) }
    }

    /** The player has loaded playlists of this stream, but none for [PLAYLIST_IDLE_MS]: it isn't loading (any more). */
    private fun playerIdle(): Boolean {
        val last = lastPlaylistAt
        return last != 0L && System.currentTimeMillis() - last > PLAYLIST_IDLE_MS
    }

    @Synchronized
    private fun stopPreparing() {
        prepareJob?.cancel()
        prepareJob = null
        preparedFor = null
    }

    /** The last ad break Twitch announced for this stream (Hermes `commercial`): when heard (ms) and its length (s). */
    @Volatile private var announced: Pair<Long, Int>? = null

    /**
     * The broadcaster of [login] just started an ad break of [lengthSeconds] (Twitch's realtime `commercial` message,
     * see ui/live/ChannelLiveViewModel): start getting the backup copy now, before the ads reach the playlist, and
     * know the break's length for the countdown even when the playlist doesn't say. If no break shows up, the
     * backup is let go again as after a break.
     */
    fun breakAnnounced(login: String, lengthSeconds: Int) {
        if (login.lowercase() != this.login || lengthSeconds <= 0) return
        announced = System.currentTimeMillis() to lengthSeconds
        if (!blocking || !useBackup || _adFree.value != null || switchedTo != null) return
        startBackup()
        if (_adBreak.value == null) stopBackupLater()
    }

    /** The announced break's end for a break on screen now: kept once known, else from its start; null if none fits. */
    private fun announcedEnd(now: Long): Long? {
        val (at, length) = announced ?: return null
        if (now - at > length * 1000L + ANNOUNCED_WINDOW_MS) return null
        return _adBreak.value?.endsAtMillis ?: (now + length * 1000L)
    }

    /** A new stream starts: forget the previous one. */
    fun reset() {
        stopPreparing()
        lastPlaylistAt = 0L
        announced = null
        _adBreak.value = null
        stopBackup()
        watchJob?.cancel()
        otherCopyJob?.cancel()
        switchedTo = null
        copies.clear()
        lastOtherCopySearch = 0L
        primaryMasterUrl = null
        primaryMediaUrl = null
        misses = 0
        requestedAds.clear()
        variants.clear()
        lastSequence.clear()
        currentVariant = null
        pausedThisBreak = false
        awaitedThisBreak = false
        lastBreakEnd = 0L
        lastInlineRefresh = 0L
        adFreeDecidedFor = null
        _adFree.value = null
    }

    /** For an instance of its own (a multi-view tile's): forget everything and stop its background work for good. */
    fun close() {
        reset()
        scope.cancel()
    }

    /**
     * The player loads the main stream again from a fresh URL (refresh, expired token): a backup it was switched
     * to is no longer playing, so the next playlists are the main stream's again.
     */
    fun streamReloaded() {
        if (switchedTo != null) {
            switchedTo = null
            watchJob?.cancel()
            otherCopyJob?.cancel()
            _adBreak.value = null
            stopBackupLater()
        }
        lastSequence.clear()
    }

    /** A playlist of a backup copy (not the main stream's). */
    fun isBackupCopy(url: String): Boolean = copies.containsKey(url)

    /** Called by the player's data source for every playlist it loads (any thread). */
    fun process(url: String, playlist: String): String {
        notePlaylist()
        val copy = copies[url]
        if ("#EXT-X-STREAM-INF" in playlist) {
            if (copy != null) {
                // A backup copy's master: the player picks among its qualities, and those playlists are that copy too.
                MasterPlaylist.parse(playlist, url).forEach { copies[it.uri] = CopyOf(copy.player, it.name) }
            } else {
                // Only the main stream's qualities matter (to pick the backup's), and only the current master's:
                // each reload or switch brings new URLs, so the old ones would just pile up.
                variants.clear()
                MasterPlaylist.parse(playlist, url).forEach { variants[it.uri] = it }
                primaryMasterUrl = url
            }
            // A fresh start of this copy (new stream, restart or switch); the other one may still be playing.
            lastSequence.keys.removeIf { copies.containsKey(it) == (copy != null) }
            return playlist
        }
        val block = blocking
        val onBackup = switchedTo
        if (copy != null) return processBackupCopy(url, playlist, copy, onBackup, block)
        if (onBackup != null) {
            // The main stream while a backup copy takes over (the outgoing player of a seamless switch): just
            // keep its ads out until the other player has the screen.
            val scan = filter(url, playlist, block, splice = block && useBackup && !otherRendition(onBackup))
            lastSequence.merge(url, scan.mediaSequence, ::maxOf)
            return scan.playlist
        }

        variants[url]?.let { currentVariant = it }
        primaryMediaUrl = url
        val withBackup = block && useBackup
        // Only the same rendition fills ad slots in place: another one's segments (a 1080p backup in a 1440p
        // stream, say) are another encoder's, and the splice is heard (pops, sound off the picture, a format change
        // mid-stream). Such a backup plays outright instead, in its own player (see below).
        val splice = withBackup && !otherRendition(backup)
        var scan = filter(url, playlist, block, splice)
        // The newest ad slots have nothing yet: the backup's playlist we have is older than this one. Get it now
        // (briefly; this runs on the player's loading thread) rather than at the next poll. At a break's very start
        // the backup may still be being looked up (its token is kept warm, so that's one playlist request): wait
        // for it a moment too, rather than hand the player a playlist that ends early and makes it stall.
        if (splice && scan.isAdBreak && scan.unfilledAdTimes.isNotEmpty()) {
            val ready = backup ?: if (awaitedThisBreak) null else run {
                awaitedThisBreak = true
                startBackup()
                awaitBackup(AWAIT_BACKUP_MS)
            }
            if (ready != null && !otherRendition(ready) && refreshBackupNow(ready)) scan = filter(url, playlist, block, splice)
        }
        lastSequence.merge(url, scan.mediaSequence, ::maxOf)
        // Look for a backup as soon as Twitch announces stitched ads, before the first ad segment even shows (but
        // not because of a marker left over from the break that just ended).
        if (withBackup && (scan.isAdBreak || (scan.adSignalled && System.currentTimeMillis() - lastBreakEnd > QUIET_AFTER_BREAK_MS))) {
            startBackup()
        }

        if (scan.isAdBreak) {
            if (block && scan.rollType != "MIDROLL") requestOnePrerollSegment(scan.adSegmentUris)
            val mode = when {
                !block -> AdBreakMode.Playing
                // Slots still empty only at the newest end: the stream plays on, the backup catches up.
                scan.fullyReplaced || (scan.replaced > 0 && scan.unfilledOnlyAtTail) -> AdBreakMode.Replaced
                else -> AdBreakMode.Paused
            }
            if (mode == AdBreakMode.Paused && scan.replaced == 0) pausedThisBreak = true
            _adBreak.value = AdBreak(scan.adBreakEndsAt?.toEpochMilli() ?: announcedEnd(System.currentTimeMillis()), scan.rollType, mode, backup?.variant?.name)
            // Backup ready but its segments don't slot in: play the backup copy itself until the break is over.
            // Only a real mismatch counts: slots newer than anything the backup has yet are just waiting for it.
            val current = backup
            if (withBackup && current != null && otherRendition(current)) {
                DebugLog.log("adblock", "Backup copy is ${current.variant.name}, the stream ${currentVariant?.name}: playing it outright, not spliced")
                switchToBackup(current)
            } else if (withBackup && current != null && scan.replaced == 0) {
                if (!scan.adsHaveTimes) {
                    switchToBackup(current)
                } else if (isMisaligned(scan.unfilledAdTimes.map { it.toEpochMilli() }, backupSegments.lastEntry()?.key)) {
                    misses++
                    if (misses >= MISSES_BEFORE_SWITCH) switchToBackup(current)
                }
            } else if (scan.replaced > 0) {
                misses = 0
            }
        } else if (scan.liveSegments > 0 && _adBreak.value != null) {
            val ended = _adBreak.value
            _adBreak.value = null
            announced = null
            stopBackupLater()
            if (ended?.blocked == true && pausedThisBreak) _restarts.tryEmit(false)
            pausedThisBreak = false
            awaitedThisBreak = false
            misses = 0
            lastBreakEnd = System.currentTimeMillis()
            // This break's ad segments are history; the set would otherwise grow with every break of a long stream.
            requestedAds.clear()
            _breakEnded.tryEmit(Unit)
        }
        return scan.playlist
    }

    /**
     * What is in [playlist], with its ads taken out while blocking ([block]) and filled from the backup copy with
     * [splice]; no segment number comes back that the player was told is gone.
     */
    private fun filter(url: String, playlist: String, block: Boolean, splice: Boolean): AdScan = AdFilter.filter(
        playlist,
        remove = block,
        replace = if (splice) ::backupSegmentAt else null,
        minMediaSequence = lastSequence[url] ?: Long.MIN_VALUE,
    )

    /**
     * A playlist of a backup copy the player was switched to: ads it gets itself are kept out. Only the copy that
     * is "on" ([onBackup]) speaks for the break; one being switched away from (the outgoing player of a seamless
     * switch, either way) is just filtered. Ads in the copy that's on: another player's copy is looked for.
     */
    private fun processBackupCopy(url: String, playlist: String, copy: CopyOf, onBackup: Backup?, block: Boolean): String {
        val scan = filter(url, playlist, block, splice = false)
        lastSequence.merge(url, scan.mediaSequence, ::maxOf)
        if (onBackup == null || onBackup.player != copy.player) return scan.playlist
        val mode = if (scan.isAdBreak) AdBreakMode.Paused else AdBreakMode.Replaced
        _adBreak.value = (_adBreak.value ?: AdBreak(null, null, mode, null))
            .copy(mode = mode, backupQuality = copy.quality ?: onBackup.variant.name)
        if (scan.isAdBreak && block && useBackup) lookForAnotherCopy(onBackup)
        return scan.playlist
    }

    /**
     * The backup copy that plays outright got ads too: switch to another player's copy if one is clean (at most
     * every [RETRY_FIND_MS]); meanwhile its ads are cut, as before.
     */
    private fun lookForAnotherCopy(current: Backup) {
        val channel = login ?: return
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (otherCopyJob?.isActive == true || now - lastOtherCopySearch < RETRY_FIND_MS) return
            lastOtherCopySearch = now
            otherCopyJob = scope.launch {
                val other = catching {
                    backups.find(channel, currentVariant, exclude = current.player)
                }.orElse { _ ->
                    null
                } ?: return@launch
                // Switched back to the main stream (or elsewhere) meanwhile: nothing to do.
                if (switchedTo !== current) return@launch
                switchedTo = other
                register(other)
                _switches.tryEmit(other.masterPlaylistUrl)
            }
        }
    }

    private fun register(copy: Backup) {
        copies[copy.masterPlaylistUrl] = CopyOf(copy.player, null)
        copies[copy.variant.uri] = CopyOf(copy.player, copy.variant.name)
    }

    /** Downloads (and discards) one not-yet-fetched ad segment, so Twitch registers the pre-roll as delivered. */
    private fun requestOnePrerollSegment(uris: List<String>) {
        val next = uris.firstOrNull { it !in requestedAds } ?: return
        requestedAds += next
        scope.launch {
            runCatching { http.newCall(Request.Builder().url(next).build()).execute().use { it.body.bytes() } }
        }
    }

    private fun switchToBackup(target: Backup) {
        if (switchedTo != null) return
        switchedTo = target
        misses = 0
        copies.clear()
        register(target)
        synchronized(this) { backupJob?.cancel() } // the player now loads the backup itself
        _switches.tryEmit(target.masterPlaylistUrl)
        watchMainStream()
    }

    /** Whether [b] is another rendition than the main stream's current one (and switching outright is possible). */
    private fun otherRendition(b: Backup?): Boolean {
        val main = currentVariant
        return b != null && main != null && seamlessSwitching && !MasterPlaylist.sameRendition(b.variant, main)
    }

    /**
     * While the backup plays (in full quality), the main stream's session goes on out of sight in its lowest
     * quality: its playlist is checked every few seconds, and the ads of a pre-roll are fetched there (one segment
     * per check, as on the main path) so Twitch counts them delivered and moves that session on. Switch back once
     * its ads are gone.
     */
    private fun watchMainStream() {
        val mainMedia = variants.values.filterNot { it.audioOnly }.minByOrNull { it.bandwidth }?.uri ?: primaryMediaUrl ?: return
        watchJob?.cancel()
        watchJob = scope.launch {
            var failures = 0
            while (isActive) {
                delay(WATCH_MS)
                var unreachable = false
                val text = catching {
                    http.textAt(mainMedia)
                }.orElse { _ ->
                    unreachable = true
                    null
                }
                // Cancelled during the request (a reload, another stream, a switch back): what it brought is about
                // a watch that is over, and must not switch a backup back that was switched to since.
                if (!isActive) break
                // The request itself failed (the network for a moment), which says nothing about the ads: going
                // back now would land in the middle of them. Only a main stream that stays out of reach is left.
                if (unreachable && ++failures < WATCH_FAILURES) continue
                failures = 0
                val scan = text?.let { AdFilter.filter(it, remove = false) }
                if (scan != null && scan.isAdBreak && scan.rollType != "MIDROLL") requestOnePrerollSegment(scan.adSegmentUris)
                // Gone (expired or stream restarted) or ad-free again: back to the main stream.
                if (scan == null || (!scan.adSignalled && scan.liveSegments > 0)) {
                    switchBack()
                    break
                }
            }
        }
    }

    private fun switchBack() {
        if (switchedTo == null) return
        switchedTo = null
        watchJob?.cancel()
        otherCopyJob?.cancel()
        _adBreak.value = null
        stopBackup()
        awaitedThisBreak = false
        lastBreakEnd = System.currentTimeMillis()
        requestedAds.clear()
        primaryMasterUrl?.let { _switches.tryEmit(it) }
        _breakEnded.tryEmit(Unit)
    }

    @Volatile private var lastInlineRefresh = 0L
    private val quickHttp by lazy { http.newBuilder().callTimeout(INLINE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build() }

    /** Fetches [target]'s playlist now (at most every [INLINE_MIN_GAP_MS]); true if it brought new segments. */
    private fun refreshBackupNow(target: Backup): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastInlineRefresh < INLINE_MIN_GAP_MS) return false
        lastInlineRefresh = now
        val newestBefore = backupSegments.lastEntry()?.key
        val text = try {
            quickHttp.textAt(target.variant.uri)
        } catch (_: Exception) {
            null
        } ?: return false
        keepSegments(AdFilter.liveSegments(text, target.variant.uri))
        val newestAfter = backupSegments.lastEntry()?.key
        return newestAfter != null && newestAfter != newestBefore
    }

    /** What [url] answers, or null for an HTTP error; blocks. */
    private fun OkHttpClient.textAt(url: String): String? =
        newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.string() else null }

    private fun keepSegments(live: List<LiveSegment>) =
        live.forEach { backupSegments[it.programDateTime.toEpochMilli()] = Replacement(it.uri, it.durationSeconds) }

    /** Waits up to [timeoutMs] for the backup search under way to find one (on the player's loading thread). */
    private fun awaitBackup(timeoutMs: Long): Backup? {
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            backup?.let { return it }
            if (synchronized(this) { backupJob?.isActive != true }) return null
            try {
                Thread.sleep(AWAIT_STEP_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return backup
            }
        }
        return backup
    }

    /** The backup segment that covers [time] (start within a second of it), if there is one yet. */
    private fun backupSegmentAt(time: Instant): Replacement? {
        val t = time.toEpochMilli()
        val candidates = listOfNotNull(backupSegments.floorEntry(t), backupSegments.ceilingEntry(t))
        return candidates.filter { abs(it.key - t) <= MATCH_TOLERANCE_MS }.minByOrNull { abs(it.key - t) }?.value
    }

    @Synchronized
    private fun startBackup() {
        if (backupJob?.isActive == true) return
        val channel = login ?: return
        backupJob = scope.launch {
            var current: Backup? = null
            // The main stream's quality the backup was picked for.
            var pickedFor: String? = null
            while (isActive) {
                // The player loads no playlists (paused, stopped, the stream over): the slots this would fill
                // aren't asked for, so nothing is fetched until they are (the first playlist then gets the
                // backup's at once, see [process]).
                if (playerIdle()) {
                    delay(REFRESH_MS)
                    continue
                }
                // A plain try: [current] is a var changed here, which a lambda would keep from smart-casting.
                try {
                    val wanted = currentVariant
                    if (current == null) {
                        current = backups.find(channel, wanted)
                        pickedFor = wanted?.name
                        backup = current
                        if (current == null) {
                            delay(RETRY_FIND_MS) // every player got ads; try again a bit later
                            continue
                        }
                    } else if (wanted != null && wanted.name != pickedFor) {
                        // The main stream changed quality mid-break: the slots from now on in the new one.
                        current = backups.inQuality(current, wanted)
                        pickedFor = wanted.name
                        backup = current
                    }
                    val segments = backups.segments(current)
                    // Its live segments are still good even when it starts getting ads itself.
                    keepSegments(segments.live)
                    // By Twitch's time, as they are kept: the phone's clock may be minutes off.
                    backupSegments.lastEntry()?.let { backupSegments.headMap(it.key - KEEP_MS).clear() }
                    if (segments.hasAds) {
                        // Look for another player's copy; keep this one if there is none.
                        backups.find(channel, currentVariant, exclude = current.player)?.let {
                            current = it
                            pickedFor = currentVariant?.name
                            backup = it
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    current = null
                }
                // Every half second during a break (the newest slots wait for it), less often while waiting for one.
                delay(if (_adBreak.value != null) BREAK_REFRESH_MS else REFRESH_MS)
            }
        }
    }

    @Volatile private var lingerJob: Job? = null

    /** A break ended: keep the backup a while in case another follows straight away, then let it go. */
    private fun stopBackupLater() {
        lingerJob?.cancel()
        lingerJob = scope.launch {
            delay(LINGER_MS)
            if (_adBreak.value == null && switchedTo == null) stopBackup()
        }
    }

    @Synchronized
    private fun stopBackup() {
        lingerJob?.cancel()
        backupJob?.cancel()
        backupJob = null
        backup = null
        backupSegments.clear()
    }

    companion object {
        const val MATCH_TOLERANCE_MS = 1_000L
        const val REFRESH_MS = 1_500L
        const val BREAK_REFRESH_MS = 500L
        const val INLINE_TIMEOUT_MS = 800L
        const val INLINE_MIN_GAP_MS = 300L
        /** How long a playlist with unfilled ad slots waits for a backup still being looked up (once per break). */
        const val AWAIT_BACKUP_MS = 700L
        const val AWAIT_STEP_MS = 25L
        const val LINGER_MS = 30_000L
        const val RETRY_FIND_MS = 5_000L
        const val KEEP_MS = 3 * 60_000L
        const val WATCH_MS = 2_000L
        /** This many checks of the main stream in a row that got no answer at all: back to it (it may be gone). */
        const val WATCH_FAILURES = 3
        /** Without a playlist from the player for this long, the backup's playlist isn't polled. */
        const val PLAYLIST_IDLE_MS = 10_000L
        const val MISSES_BEFORE_SWITCH = 2
        const val QUIET_AFTER_BREAK_MS = 60_000L
        /** An announced break must reach the playlist within its length plus this to count as that break. */
        const val ANNOUNCED_WINDOW_MS = 30_000L

        /**
         * Whether ad slots at [unfilledAdTimes] (ms) failed to match although the backup has segments that new
         * ([newestBackupMs]): the copies don't line up. Slots newer than that are just waiting for the backup.
         */
        fun isMisaligned(unfilledAdTimes: List<Long>, newestBackupMs: Long?): Boolean =
            newestBackupMs != null && unfilledAdTimes.any { it <= newestBackupMs - MATCH_TOLERANCE_MS }
    }
}

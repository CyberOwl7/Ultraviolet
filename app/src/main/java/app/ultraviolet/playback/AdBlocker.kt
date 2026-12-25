package app.ultraviolet.playback

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.AdFilter
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.AdSplicer
import app.ultraviolet.twitch.playback.Backup
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.CopyWindow
import app.ultraviolet.twitch.playback.LowLatencyPlaylist
import app.ultraviolet.twitch.playback.MasterPlaylist
import app.ultraviolet.twitch.playback.PlayerIdentity
import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.Splice
import app.ultraviolet.twitch.playback.Variant
import app.ultraviolet.twitch.text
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
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class AdBreakMode {
    /** Ads are blocked and nothing replaces them yet: the stream waits. */
    Paused,
    /** Ads are blocked and an ad-free backup copy of the stream fills the break. */
    Replaced,
    /** Ads play (Support mode, or blocking off). */
    Playing,
}

/**
 * An ad break in the stream that is playing. [atLiveEdge]: what plays in it is as close to live as the stream itself
 * (the ad-free copy has the segments still being made too), so the distance to live needn't grow for it.
 * [recording]: the break is filled from the stream's recording, which is around 20 s behind live;
 * [recordingBehindMs]: how much older it is than its times say, when known.
 */
data class AdBreak(
    val endsAtMillis: Long?,
    val rollType: String?,
    val mode: AdBreakMode,
    val backupQuality: String?,
    val atLiveEdge: Boolean = false,
    val recording: Boolean = false,
    val recordingBehindMs: Long? = null,
) {
    val blocked: Boolean get() = mode != AdBreakMode.Playing
}

/**
 * Ad blocking for the one stream that plays. The visible channel screen sets the policy ([setPolicy]); the player
 * service runs every playlist through [process] (see PlaylistFilteringDataSource), restarts playback when asked on
 * [restarts] and switches streams when asked on [switches].
 *
 * During a blocked ad break, in this order:
 * 1. As soon as Twitch announces stitched ads (a few seconds before the first), look for an ad-free copy of the
 *    stream (BackupStreams).
 * 2. Play on from the copy's segments, spliced into the stream's own playlist where the ads would start and back
 *    where the stream has the next moment itself (AdSplicer): the player sees one stream without a break in it.
 *    When the copy's playlist we have is older than the stream's, it is fetched again right then.
 * 3. If the copy can't be spliced in (nothing tells which moment its segments hold, or it is another rendition),
 *    switch the player to the copy outright and watch the main stream in the background; switch back when its ads
 *    are over. The service does that seamlessly where it can (a second player, see StreamSwitcher), so for a few
 *    seconds both copies' playlists come through here: which copy a playlist belongs to goes by its URL
 *    ([copies]), not by which copy is "on". Should the copy get ads itself, another player's copy is looked for and
 *    switched to the same way.
 * 4. No live copy without ads: go on from the stream's own recording (RecordingStreams), some 20 s behind, and back
 *    to live once the ads are over.
 * 5. None of these: the ads are cut and the stream waits.
 * The copy is kept for a while after a break, in case another follows; the likeliest ones are fetched as soon as a
 * stream starts (BackupStreams.prepare), so pre-rolls find them ready.
 *
 * Every load of a master playlist's URL is a new visitor to Twitch, who gets ads of their own. So where the player
 * loads a stream again that is already open here (switching to a copy and back, audio only), it is handed the master
 * playlist it was opened with ([keepSession]).
 */
@Singleton
class AdBlocker @Inject constructor(
    private val backups: BackupStreams,
    private val recordings: RecordingStreams,
    private val http: OkHttpClient,
) {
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
    private val splicer = AdSplicer()
    private val variants = ConcurrentHashMap<String, Variant>()          // media playlist URL -> its quality
    @Volatile private var currentVariant: Variant? = null
    @Volatile private var backup: Backup? = null
    /** [backup]'s live end, as last read; without a [backup], the newest part of the stream's recording. */
    @Volatile private var copyWindow: CopyWindow? = null
    /** The recording's quality, when it is the one in [copyWindow]. */
    @Volatile private var recordingQuality: String? = null
    /** This break is being filled from the recording: it stays that way until the break is over. */
    @Volatile private var onRecording = false
    /** The last search found no ad-free copy (until the next one does). */
    @Volatile private var noCopyFound = false
    /** The next segments have to come from the copy: its playlist is read more often. */
    @Volatile private var adsNear = false
    @Volatile private var pausedThisBreak = false
    /** This break's first playlist already waited for the backup search ([awaitCopy]): don't hold up the rest. */
    @Volatile private var awaitedThisBreak = false
    private var backupJob: Job? = null
    /** When the first playlist of this stream came in (0: none yet): ads soon after are the ones it starts with. */
    @Volatile private var startedAt = 0L
    /** Master playlists the player was given, by URL: see [keepSession]. */
    private val masters = ConcurrentHashMap<String, Master>()
    private class Master(val text: String, val at: Long)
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
    /** Playlists in a row of this break that lacked the segments still being made. */
    @Volatile private var behindEdge = 0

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
        if (changed && _adBreak.value != null) startOver()
    }

    private fun startOver() {
        splicer.clear()
        numbering++
        _restarts.tryEmit(true)
    }

    /** Changes when the numbers of the segments given to the player start over, at the same playlist URLs. */
    @Volatile var numbering = 0
        private set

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
     * Gets the likeliest copies ahead of time when blocking needs them and ads are possible, and keeps them going
     * while the stream plays (BackupStreams.KEEP_WARM_MS): a break, whenever it comes, then costs one playlist
     * request before the copy fills it, not a token and a master playlist first, and a copy that has been open
     * since before a break mostly has no ads in it.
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
                // by the data saver, reading them is wasted. The first playlist after a pause does it at once
                // instead ([notePlaylist]).
                if (System.currentTimeMillis() - lastPlaylistAt < BackupStreams.KEEP_WARM_MS) backups.prepare(name)
            }
        }
    }

    /** When the player last loaded a playlist (0: not since this stream started). */
    @Volatile private var lastPlaylistAt = 0L

    /** A playlist came in: after a while without any (paused, stopped), the kept-warm copies are read again now. */
    private fun notePlaylist() {
        val now = System.currentTimeMillis()
        if (startedAt == 0L) startedAt = now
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
        startedAt = 0L
        masters.clear()
        primaryMasterUrl = null
        primaryMediaUrl = null
        misses = 0
        behindEdge = 0
        onRecording = false
        variants.clear()
        splicer.clear()
        currentVariant = null
        pausedThisBreak = false
        awaitedThisBreak = false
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
        startedAt = 0L
    }

    /** A playlist of a backup copy (not the main stream's). */
    fun isBackupCopy(url: String): Boolean = copies.containsKey(url)

    /**
     * The player is about to load the master playlist at [url] again, not because anything is wrong with it: it is
     * handed the one it had, so it goes on in the same session at Twitch rather than start a new one, with new
     * ads. False when there is none (or an old one, whose playlists may no longer answer).
     */
    fun keepSession(url: String): Boolean {
        val master = masters[url]?.takeIf { System.currentTimeMillis() - it.at < BackupStreams.SESSION_MAX_MS } ?: return false
        PrimedPlaylists.put(url, master.text)
        return true
    }

    /**
     * Called by the player's data source for every playlist it loads (any thread). [lowLatency]: the player is given
     * Twitch's low-latency segments (LowLatencyPlaylist), so the ones of a break have to have them too.
     */
    fun process(url: String, playlist: String, lowLatency: Boolean = false): String {
        notePlaylist()
        val copy = copies[url]
        if ("#EXT-X-STREAM-INF" in playlist) {
            // The time of a session is when it was opened, not when its playlist was handed out again.
            masters.compute(url) { _, old -> if (old?.text == playlist) old else Master(playlist, System.currentTimeMillis()) }
            if (copy != null) {
                // A backup copy's master: the player picks among its qualities, and those playlists are that copy too.
                MasterPlaylist.parse(playlist, url).forEach { copies[it.uri] = CopyOf(copy.player, it.name) }
            } else {
                // Only the main stream's qualities matter (to pick the backup's), and only the current master's:
                // each reload or switch brings new URLs, so the old ones would just pile up.
                variants.clear()
                MasterPlaylist.parse(playlist, url).forEach { variants[it.uri] = it }
                primaryMasterUrl?.takeIf { it != url }?.let(masters::remove)
                primaryMasterUrl = url
            }
            return playlist
        }
        val block = blocking
        val onBackup = switchedTo
        if (copy != null) return processBackupCopy(url, playlist, copy, onBackup, block, lowLatency)
        if (onBackup != null) {
            // The main stream while a backup copy takes over (the outgoing player of a seamless switch): just
            // keep its ads out until the other player has the screen.
            return if (block) splicer.splice(url, playlist, windowFor(onBackup), lowLatency).playlist else playlist
        }

        variants[url]?.let { currentVariant = it }
        primaryMediaUrl = url
        val scan = AdFilter.scan(playlist)
        // Ads at the playlist's front that are over don't count: the stream itself has long gone on behind them.
        val adsInTheWay = scan.isAdBreak && !scan.backToLive
        if (!block) {
            if (!adsInTheWay && splicer.altered) {
                // Blocking was on in an earlier break: the player goes on with the numbers it was given since. Not
                // possible with ads among them: it starts over when they come.
                if (scan.liveSegments > 0 && _adBreak.value != null) endBreak()
                return splicer.splice(url, playlist, null, lowLatency).playlist
            }
            if (adsInTheWay) {
                if (splicer.altered) startOver()
                _adBreak.value = AdBreak(endOf(scan.adBreakEndsAt?.toEpochMilli()), scan.rollType, AdBreakMode.Playing, null)
            } else if (scan.liveSegments > 0 && _adBreak.value != null) {
                endBreak()
            }
            return playlist
        }
        // Look for a copy as soon as Twitch announces ads, before the first one even shows.
        if (useBackup && (adsInTheWay || scan.adAhead)) startBackup()
        val splice = spliceWithCopy(url, playlist, lowLatency)
        if (splice.onRecording && !onRecording) DebugLog.log("adblock", "No live copy without ads: going on from the stream's recording")
        onRecording = splice.onRecording

        if (adsInTheWay || splice.onCopy) {
            val mode = when {
                splice.starved -> AdBreakMode.Paused
                splice.onCopy -> AdBreakMode.Replaced
                // The copy's next segment is about to come, or the stream's first one after the ads just did.
                else -> _adBreak.value?.mode ?: AdBreakMode.Replaced
            }
            if (mode == AdBreakMode.Paused) pausedThisBreak = true
            behindEdge = if (lowLatency && !splice.lowLatency) behindEdge + 1 else 0
            _adBreak.value = AdBreak(
                endOf(scan.adBreakEndsAt?.toEpochMilli()), scan.rollType, mode, backup?.variant?.name ?: recordingQuality,
                atLiveEdge = mode == AdBreakMode.Replaced && !splice.onRecording && behindEdge < BEHIND_EDGE_PLAYLISTS,
                recording = splice.onRecording,
                recordingBehindMs = splice.recordingBehindMs,
            )
        } else if (scan.liveSegments > 0 && _adBreak.value != null) {
            endBreak()
        }
        val current = backup
        if (useBackup && current != null && (adsInTheWay || scan.adAhead)) {
            // The copy is there but can't be spliced in: play the copy itself until the break is over.
            misses = if (splice.misaligned) misses + 1 else 0
            if (otherRendition(current)) {
                DebugLog.log("adblock", "Backup copy is ${current.variant.name}, the stream ${currentVariant?.name}: playing it outright, not spliced")
                switchToBackup(current)
            } else if (misses >= MISSES_BEFORE_SWITCH) {
                switchToBackup(current)
            }
        }
        return splice.playlist
    }

    /** The break on screen is over: the stream itself goes on. */
    private fun endBreak() {
        val ended = _adBreak.value
        _adBreak.value = null
        announced = null
        stopBackupLater()
        if (ended?.blocked == true && pausedThisBreak) _restarts.tryEmit(false)
        pausedThisBreak = false
        awaitedThisBreak = false
        misses = 0
        behindEdge = 0
        _breakEnded.tryEmit(Unit)
    }

    private fun endOf(inPlaylist: Long?): Long? = inPlaylist ?: announcedEnd(System.currentTimeMillis())

    /**
     * The main stream's [playlist] with the copy in place of its ads. Where that leaves the player without the next
     * segments, the copy's playlist we have may just be older than this one: it is fetched now (briefly; this runs
     * on the player's loading thread) rather than at the next poll. At a break's very start the copy may still be
     * being looked up: that is waited for a moment too, rather than hand the player a playlist that ends early and
     * makes it stall. A stream that starts with ads is waited for longer: the player has nothing to show yet, and
     * would look at an empty playlist again only seconds later.
     */
    private fun spliceWithCopy(url: String, playlist: String, lowLatency: Boolean): Splice {
        val splice = splicer.splice(url, playlist, windowFor(backup), lowLatency)
        adsNear = splice.needsCopy
        if (!useBackup || !splice.needsCopy || (splice.onCopy && splice.lowLatency)) return splice
        if (copyWindow == null && !awaitedThisBreak) {
            awaitedThisBreak = true
            startBackup()
            awaitCopy(if ("#EXTINF" in splice.playlist) AWAIT_BACKUP_MS else AWAIT_START_MS)
        } else {
            val ready = backup ?: return splice
            if (otherRendition(ready) || !refreshCopyNow(ready)) return splice
        }
        val window = windowFor(backup) ?: return splice
        return splicer.splice(url, playlist, window, lowLatency)
    }

    /** What [copy] has to splice in, if it is the kind that can be: not another rendition. */
    private fun windowFor(copy: Backup?): CopyWindow? {
        if (!useBackup) return null
        if (copy == null) return copyWindow?.takeIf { it.recording }
        // Only the same rendition goes on in place: another one's segments (a 1080p copy in a 1440p stream, say) are
        // another encoder's, and the splice is heard (pops, sound off the picture, a format change mid-stream). Such
        // a copy plays outright instead, in its own player.
        return if (otherRendition(copy)) null else copyWindow
    }

    /**
     * A playlist of a backup copy the player was switched to: ads it gets itself are kept out. Only the copy that
     * is "on" ([onBackup]) speaks for the break; one being switched away from (the outgoing player of a seamless
     * switch, either way) is just filtered. Ads in the copy that's on: another player's copy is looked for.
     */
    private fun processBackupCopy(url: String, playlist: String, copy: CopyOf, onBackup: Backup?, block: Boolean, lowLatency: Boolean): String {
        if (!block) return playlist
        val splice = splicer.splice(url, playlist, null, lowLatency)
        if (onBackup == null || onBackup.player != copy.player) return splice.playlist
        val scan = AdFilter.scan(playlist)
        val mode = if (splice.starved) AdBreakMode.Paused else AdBreakMode.Replaced
        _adBreak.value = (_adBreak.value ?: AdBreak(null, null, mode, null)).copy(
            mode = mode,
            backupQuality = copy.quality ?: onBackup.variant.name,
            atLiveEdge = mode == AdBreakMode.Replaced && (!lowLatency || splice.lowLatency || LowLatencyPlaylist.hasPrefetch(playlist)),
        )
        if (useBackup && (splice.starved || scan.adAhead)) lookForAnotherCopy(onBackup)
        return splice.playlist
    }

    /**
     * The backup copy that plays outright gets ads too: switch to another player's copy if one is clean (at most
     * every [RETRY_FIND_MS]); meanwhile its ads are cut, as before.
     */
    private fun lookForAnotherCopy(current: Backup) {
        val channel = login ?: return
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (otherCopyJob?.isActive == true || now - lastOtherCopySearch < RETRY_FIND_MS) return
            lastOtherCopySearch = now
            otherCopyJob = scope.launch {
                val other = findBetter(channel, current) ?: return@launch
                // Switched back to the main stream (or elsewhere) meanwhile: nothing to do.
                if (switchedTo !== current) return@launch
                switchedTo = other
                register(other)
                _switches.tryEmit(other.masterPlaylistUrl)
            }
        }
    }

    /** Another player's copy that has no ads and none announced, now that [current] does; null if there is none. */
    private suspend fun findBetter(channel: String, current: Backup): Backup? = catching {
        backups.find(channel, currentVariant, exclude = current.player)?.takeIf { other ->
            backups.segments(other).let { !it.ads && !it.adsSoon }
        }
    }.orElse { _ ->
        null
    }

    private fun register(copy: Backup) {
        copies[copy.masterPlaylistUrl] = CopyOf(copy.player, null)
        copies[copy.variant.uri] = CopyOf(copy.player, copy.variant.name)
        // The player is given the playlist the copy was found with: see [keepSession].
        if (copy.masterPlaylist.isNotEmpty()) {
            masters[copy.masterPlaylistUrl] = Master(copy.masterPlaylist, System.currentTimeMillis())
            keepSession(copy.masterPlaylistUrl)
        }
    }

    private fun switchToBackup(target: Backup) {
        if (switchedTo != null) return
        switchedTo = target
        misses = 0
        masters.keys.removeIf { it != primaryMasterUrl }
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
     * quality: its playlist is read every few seconds, and playback goes back there once it has enough of the stream
     * itself again after its ads to start from.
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
                val scan = text?.let { AdFilter.scan(it) }
                // Gone (expired or stream restarted) or back to the stream itself.
                if (scan == null || (scan.backToLive && (!scan.isAdBreak || scan.liveTail >= SWITCH_BACK_SEGMENTS))) {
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
        pausedThisBreak = false
        primaryMasterUrl?.let {
            keepSession(it)
            _switches.tryEmit(it)
        }
        _breakEnded.tryEmit(Unit)
    }

    @Volatile private var lastInlineRefresh = 0L
    private val quickHttp by lazy { http.newBuilder().callTimeout(INLINE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build() }

    /** Reads [target]'s playlist now (at most every [INLINE_MIN_GAP_MS]); true if that gave its live end. */
    private fun refreshCopyNow(target: Backup): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastInlineRefresh < INLINE_MIN_GAP_MS) return false
        lastInlineRefresh = now
        val text = try {
            quickHttp.textAt(target.variant.uri)
        } catch (_: Exception) {
            null
        } ?: return false
        if (backup !== target) return false
        copyWindow = backups.read(target, text).window
        return true
    }

    /** What [url] answers, or null for an HTTP error; blocks. */
    private fun OkHttpClient.textAt(url: String): String? =
        newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.text() else null }

    /** Waits up to [timeoutMs] for the search under way to find a copy (on the player's loading thread). */
    private fun awaitCopy(timeoutMs: Long) {
        val until = System.currentTimeMillis() + timeoutMs
        while (copyWindow == null && !noCopyFound && System.currentTimeMillis() < until) {
            if (synchronized(this) { backupJob?.isActive != true }) return
            try {
                Thread.sleep(AWAIT_STEP_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    @Synchronized
    private fun startBackup() {
        if (backupJob?.isActive == true) return
        val channel = login ?: return
        noCopyFound = false
        backupJob = scope.launch {
            // The main stream's quality the copy was picked for.
            var pickedFor: String? = null
            var failures = 0
            var betterSearch: Job? = null
            var lastBetterSearch = 0L
            while (isActive) {
                // The player loads no playlists (paused, stopped, the stream over): what this would fill isn't
                // asked for, so nothing is fetched until it is (the first playlist then gets the copy's at once,
                // see [spliceWithCopy]).
                if (playerIdle()) {
                    delay(REFRESH_MS)
                    continue
                }
                val wanted = currentVariant
                val current = backup
                if (current == null && onRecording) {
                    // The player has jumped back once to go on with it. It stays there until the break is over
                    // rather than jump to a live copy now and maybe back again.
                    readRecording(channel, wanted)
                    delay(RECORDING_REFRESH_MS)
                    continue
                }
                if (current == null) {
                    val found = catching {
                        val atStart = _adBreak.value?.rollType == "PREROLL" || System.currentTimeMillis() - startedAt < STREAM_START_MS
                        backups.find(channel, wanted, streamStart = atStart)
                    }.orElse { _ ->
                        null
                    }
                    if (!isActive) break
                    pickedFor = wanted?.name
                    failures = 0
                    backup = found
                    if (found != null) {
                        copyWindow = null
                        noCopyFound = false
                    } else {
                        // Every player got ads: the recording then. Until it is needed, a live copy is still looked for.
                        noCopyFound = !readRecording(channel, wanted)
                        delay(RETRY_FIND_MS)
                    }
                    continue
                }
                if (wanted != null && wanted.name != pickedFor) {
                    // The main stream changed quality mid-break: from now on in the new one.
                    pickedFor = wanted.name
                    backup = backups.inQuality(current, wanted)
                    continue
                }
                val read = catching {
                    backups.segments(current)
                }.orElse { _ ->
                    null
                }
                if (!isActive) break
                if (read == null) {
                    // Once is a network blip; then another one.
                    if (++failures >= COPY_FAILURES) {
                        backup = null
                        copyWindow = null
                    }
                } else if (backup === current) {
                    failures = 0
                    // Its live segments are still good even when it starts getting ads itself.
                    copyWindow = read.window
                    val now = System.currentTimeMillis()
                    if ((read.ads || read.adsSoon) && betterSearch?.isActive != true && now - lastBetterSearch >= RETRY_FIND_MS) {
                        // Look for another player's copy meanwhile; keep this one if there is none.
                        lastBetterSearch = now
                        betterSearch = launch {
                            val other = findBetter(channel, current)
                            if (other != null && backup === current) backup = other
                        }
                    }
                }
                // Every half second during a break (the next segments wait for it), less often while waiting for one.
                delay(if (_adBreak.value != null || adsNear) BREAK_REFRESH_MS else REFRESH_MS)
            }
        }
    }

    /** Reads the newest part of [channel]'s recording into [copyWindow]; false if there is none (any more). */
    private suspend fun readRecording(channel: String, wanted: Variant?): Boolean {
        val newest = catching {
            recordings.newest(channel, wanted)
        }.orElse { e ->
            DebugLog.warn("adblock", "Couldn't read the stream's recording (${e.javaClass.simpleName})")
            // One failed request: what is known of it still stands.
            return copyWindow?.recording == true
        }
        // A copy was found, or the break ended, while it was read.
        if (backup != null || backupJob?.isActive != true) return newest != null
        recordingQuality = newest?.quality
        copyWindow = newest?.window
        return newest != null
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
        copyWindow = null
        recordingQuality = null
        noCopyFound = false
    }

    companion object {
        const val REFRESH_MS = 1_500L
        const val BREAK_REFRESH_MS = 500L
        const val INLINE_TIMEOUT_MS = 800L
        const val INLINE_MIN_GAP_MS = 300L
        /** How long a playlist with unfilled ad slots waits for a backup still being looked up (once per break). */
        const val AWAIT_BACKUP_MS = 700L
        /** The same for a stream that starts with ads, while the player has nothing at all to play. */
        const val AWAIT_START_MS = 3_000L
        const val AWAIT_STEP_MS = 25L
        const val LINGER_MS = 30_000L
        const val RETRY_FIND_MS = 3_000L
        /** How often the stream's recording is looked at while it plays: something new is in it every 10 s. */
        const val RECORDING_REFRESH_MS = 2_000L
        /** This many failed requests in a row for the copy's playlist: another copy. */
        const val COPY_FAILURES = 2
        /** Ads within this time of a stream's first playlist are the ones it starts with. */
        const val STREAM_START_MS = 90_000L
        const val WATCH_MS = 2_000L
        /** This many checks of the main stream in a row that got no answer at all: back to it (it may be gone). */
        const val WATCH_FAILURES = 3
        /** Without a playlist from the player for this long, the backup's playlist isn't polled. */
        const val PLAYLIST_IDLE_MS = 10_000L
        const val MISSES_BEFORE_SWITCH = 2
        /** This many of the stream's own segments after its ads are enough to start playing there again. */
        const val SWITCH_BACK_SEGMENTS = 5
        /** This many playlists in a row without the segments still being made: the copy isn't as close to live. */
        const val BEHIND_EDGE_PLAYLISTS = 3
        /** An announced break must reach the playlist within its length plus this to count as that break. */
        const val ANNOUNCED_WINDOW_MS = 30_000L
    }
}

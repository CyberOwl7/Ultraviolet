package app.ultraviolet.drops

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.language.AppTexts
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.notify.ensureNotificationChannel
import app.ultraviolet.notify.inQuietHours
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.gql.DropCampaign
import app.ultraviolet.twitch.gql.DropClaimResult
import app.ultraviolet.twitch.gql.DropSession
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.gql.DropsInventory
import app.ultraviolet.twitch.gql.TimedDrop
import app.ultraviolet.twitch.live.DropEvent
import app.ultraviolet.twitch.live.DropEvents
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Twitch drops for the twitch.tv web login: what is being earned (Twitch's inventory, read with [DropsGql]), live
 * progress and "earned" events from the viewer's drops topic on Hermes ([DropEvents]) while something plays, and
 * claiming (automatically when [DropsSettings.autoClaim], else from the Drops window or the pop-up on the player).
 * Each earned or claimed drop goes into the Drops window's list ([notes], kept per account in [FILE]), the chat of
 * the channel it was earned in ([chatEvents]) and, if wanted, a notification (quiet hours apply).
 *
 * Progress itself comes from the minutes the app reports as watched (Settings › Watch streak, "minute-watched"), or
 * from Twitch presence; this class only reads and claims.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class Drops @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gql: DropsGql,
    private val hermes: HermesClient,
    private val webLogin: WebLoginStore,
    private val directory: ChannelDirectory,
    private val nowPlaying: NowPlaying,
    /** Whether anything plays (main player, multi-view tile, background lurk): drops progress then. */
    private val watches: app.ultraviolet.streaks.WatchReporter,
    private val notificationPrefs: NotificationPrefs,
    val prefs: DropsPrefs,
    @AppScope private val scope: CoroutineScope,
) {
    private val inventory = MutableStateFlow<DropsInventory?>(null)
    private val progress = MutableStateFlow<Map<String, DropEvent.Progress>>(emptyMap())
    private val instances = MutableStateFlow<Map<String, String>>(emptyMap())
    private val claimedHere = MutableStateFlow<Set<String>>(emptySet())
    /** Campaigns the viewer hid because their game account isn't linked (DropsPrefs.hidden). */
    private val hidden: StateFlow<Set<String>> = prefs.hidden.stateIn(scope, SharingStarted.Eagerly, emptySet())
    /** Unlinked campaigns whose reminder was answered "later" since the app started (asked again next time). */
    private val putOff = MutableStateFlow<Set<String>>(emptySet())
    /** "Remind me later": no link reminder at all until the app starts again. */
    private val allPutOff = MutableStateFlow(false)

    /**
     * The inventory with what came live since it was read, without the hidden campaigns; null before the first read
     * (or without a web login).
     */
    val view: StateFlow<DropsInventory?> = combine(inventory, progress, instances, claimedHere, hidden) { inv, p, i, c, h ->
        inv?.let { DropsState.hide(DropsState.apply(it, p, i, c), h) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The inventory with what came live, hidden campaigns included. */
    private fun raw(): DropsInventory? =
        inventory.value?.let { DropsState.apply(it, progress.value, instances.value, claimedHere.value) }

    /** [view] as it is right now (the state flow follows a moment later). */
    private fun current(): DropsInventory? = raw()?.let { DropsState.hide(it, hidden.value) }

    /** Drop IDs of the hidden campaigns: nothing about them shows or pops up. */
    private val hiddenDrops: StateFlow<Set<String>> = combine(inventory, hidden) { inv, h -> DropsState.hiddenDrops(inv, h) }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * A campaign in progress whose drops can't be claimed until its game account is linked: the reminder to show
     * (link it, or hide the campaign). Null when there's none to ask about.
     */
    val linkReminder: StateFlow<DropCampaign?> = combine(view, putOff, allPutOff, prefs.settings) { v, later, allLater, s ->
        if (allLater || !s.linkReminders) null else DropsState.linkReminder(v, later)
    }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** How many campaigns are hidden (the window offers to show them again). */
    val hiddenCount: StateFlow<Int> = hidden.map { it.size }.stateIn(scope, SharingStarted.Eagerly, 0)

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _problem = MutableStateFlow<Int?>(null)
    /** Why the inventory couldn't be read (a string resource), or null. */
    val problem: StateFlow<Int?> = _problem.asStateFlow()

    private val _claiming = MutableStateFlow<Set<String>>(emptySet())
    /** Drop IDs being claimed right now. */
    val claiming: StateFlow<Set<String>> = _claiming.asStateFlow()

    private val _notes = MutableStateFlow<List<DropNote>>(emptyList())
    val notes: StateFlow<List<DropNote>> = _notes.asStateFlow()

    /** Unread notes plus drops waiting to be claimed: the count on the menu entry. */
    val badge: StateFlow<Int> = combine(_notes, view) { n, v -> n.count { !it.read } + (v?.claimable?.size ?: 0) }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    private val _open = MutableStateFlow(false)
    /** The Drops window is open. */
    val open: StateFlow<Boolean> = _open.asStateFlow()

    /** The twitch.tv web login is there (drops need it). */
    val hasLogin: StateFlow<Boolean> = webLogin.login.map { it != null }.stateIn(scope, SharingStarted.Eagerly, webLogin.login.value != null)

    /** Channel ID → what it earns, from progress events and session reads. */
    private val channelSessions = MutableStateFlow<Map<String, DropSession>>(emptyMap())

    private val notices = MutableSharedFlow<Pair<String, ChatEvent.Notice>>(extraBufferCapacity = 8)
    private val _finished = MutableSharedFlow<DropPopup>(extraBufferCapacity = 8)
    /** Drops earned, in any channel, as they are claimed (or can't be): a pop-up for each; nothing is replayed. */
    val finished: SharedFlow<DropPopup> = _finished.asSharedFlow()
    // Touched from several coroutines of the app scope (Dispatchers.Default, so several threads) at once.
    /** Drop instances claimed here, or tried and not to be tried again by itself. */
    private val tried: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Drop instances the viewer was told are ready to claim: said once. */
    private val announced: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Drop instance → how often its claim failed ([MAX_CLAIM_TRIES]). */
    private val claimFails = ConcurrentHashMap<String, Int>()
    private val refreshLock = Mutex()
    @Volatile private var lastRefreshMs = 0L
    @Volatile private var owner: String? = null
    @Volatile private var refreshJob: Job? = null
    @Volatile private var pendingRefresh: Job? = null

    private val json = Json { ignoreUnknownKeys = true }
    private val file = SafeFile(File(context.filesDir, FILE))
    private val writes = Dispatchers.IO.limitedParallelism(1)

    @Serializable
    private data class Stored(val owner: String, val notes: List<DropNote>)

    init {
        scope.launch {
            webLogin.login.collectLatest { login -> switchAccount(login) }
        }
        // Only while a stream plays (screen, mini player, background lurk or multi-view): that's when drops progress.
        scope.launch {
            combine(webLogin.login, watches.watching) { login, playing -> login to playing }
                .distinctUntilChanged()
                .collectLatest { (login, playing) -> if (login != null && playing) follow(login) }
        }
    }

    // ---- The window -------------------------------------------------------------------------------------------

    fun openWindow() {
        _open.value = true
        refresh()
    }

    fun closeWindow() {
        _open.value = false
        if (_notes.value.none { !it.read }) return
        _notes.update { list -> list.map { it.copy(read = true) } }
        save()
    }

    fun clearNotes() {
        _notes.value = emptyList()
        save()
    }

    /** The link reminder was answered "Link account" or put off: not asked again about [campaign] until next start. */
    fun remindLater(campaign: DropCampaign) {
        putOff.update { it + campaign.id }
    }

    /** "Remind me later": no link reminder, for any campaign, until the app starts again. */
    fun remindAllLater() {
        allPutOff.value = true
    }

    /** "Don't remind me again" (confirmed): link reminders stay off until turned on in the Drops window. */
    fun stopLinkReminders() {
        allPutOff.value = true
        scope.launch { prefs.setLinkReminders(false) }
    }

    /**
     * The viewer doesn't want [campaign] while its game account isn't linked: it leaves the window, the pop-ups
     * and the count, and its notes and notifications go. It shows again once linked, or with [showHidden].
     */
    fun hideCampaign(campaign: DropCampaign) {
        putOff.update { it + campaign.id }
        val noteIds = campaign.drops.flatMap { d -> DropNote.Kind.entries.map { "${it.name}:${d.id}" } }.toSet()
        if (_notes.value.any { it.id in noteIds }) {
            _notes.update { list -> list.filterNot { it.id in noteIds } }
            save()
        }
        val nm = NotificationManagerCompat.from(context)
        noteIds.forEach { nm.cancel(NOTIFICATION_TAG, it.hashCode()) }
        scope.launch { prefs.hide(campaign.id) }
    }

    /** Brings the hidden campaigns back (they're reminded about again). */
    fun showHidden() {
        putOff.value = emptySet()
        scope.launch { prefs.showHidden() }
    }

    /** A drops notification was tapped: MainActivity passes its intent here. */
    fun handle(intent: Intent?) {
        if (intent?.action == ACTION_OPEN) openWindow()
    }

    // ---- Reading ----------------------------------------------------------------------------------------------

    /** Reads the inventory again (now, unless a read is running). */
    @Synchronized
    fun refresh(): Job {
        refreshJob?.takeIf { it.isActive }?.let { return it }
        return scope.launch { read() }.also { refreshJob = it }
    }

    private suspend fun read() = refreshLock.withLock {
        if (!gql.hasLogin) {
            inventory.value = null
            _problem.value = null
            return@withLock
        }
        val account = owner
        _loading.value = true
        try {
            catching { gql.inventory() }
                .onSuccess { inv ->
                    // The web login changed meanwhile: this is the other account's inventory (switchAccount cleared it).
                    if (owner != account) return@onSuccess
                    lastRefreshMs = System.currentTimeMillis()
                    // Fresh minutes and IDs from Twitch replace what came live before.
                    inventory.value = inv
                    progress.value = emptyMap()
                    instances.value = emptyMap()
                    claimedHere.value = emptySet()
                    _problem.value = null
                    if (inv != null) DebugLog.log(TAG, "Inventory: ${inv.inProgress.size} campaigns in progress, ${inv.claimable.size} to claim, ${inv.available.size} others")
                }
                .onFailure {
                    DebugLog.warn(TAG, "Inventory not available: ${it.javaClass.simpleName}")
                    _problem.value = R.string.drops_unavailable
                }
        } finally {
            _loading.value = false
        }
        claimWaiting()
    }

    /** Auto-claim on: claims what the last read found earned and not tried yet. */
    private suspend fun claimWaiting() {
        if (!prefs.current().autoClaim) return
        val inv = current() ?: return
        val waiting = DropsState.toClaim(inv, tried)
        if (waiting.isEmpty()) return
        val channelId = playingChannelId()
        waiting.forEach { (c, d) -> claim(c, d, channelId) }
    }

    /**
     * What Twitch says [channelId] earns now (for the pop-up on its player); remembered for [channelDrop]. False when
     * it couldn't be read.
     */
    suspend fun readSession(channelId: String): Boolean {
        if (!gql.hasLogin || channelId.isBlank()) return false
        return catching { gql.currentSession(channelId) }
            .onSuccess { s ->
                channelSessions.update { m ->
                    if (s == null) m - channelId else m + (channelId to s)
                }
                // A drop the inventory doesn't know yet (a campaign just started): read it again, not too often.
                if (s != null && inventory.value?.drop(s.dropId) == null) refreshIfStale()
            }
            .onFailure { DebugLog.warn(TAG, "Drop session not available: ${it.javaClass.simpleName}") }
            .isSuccess
    }

    /** The drop [channelId] earns, live; null when none (or unknown). */
    fun channelDrop(channelId: String): Flow<ChannelDrop?> = combine(view, channelSessions, hiddenDrops) { inv, sessions, hid ->
        val s = sessions[channelId]?.takeIf { it.dropId !in hid }
        DropsState.channelDrop(inv, s?.dropId, s?.currentMinutes ?: 0, s?.requiredMinutes ?: 0)
    }.distinctUntilChanged()

    /** The drop [channelId] was last seen earning (live progress or a session read), or null. */
    fun earningIn(channelId: String): String? = channelSessions.value[channelId]?.dropId

    /**
     * Campaigns in progress that still have a drop to earn by watching, the one ending soonest first: what DropFarm
     * lurks for. Reads the inventory again first when it is older than a minute.
     */
    suspend fun farmTargets(): List<DropCampaign> {
        if (stale) read()
        return DropsState.farmTargets(current(), System.currentTimeMillis())
    }

    /** The drop cards for [channelId]'s chat, as they happen (nothing is replayed). */
    fun chatEvents(channelId: String): Flow<ChatEvent> = notices.filter { it.first == channelId }.map { it.second }

    private val stale get() = System.currentTimeMillis() - lastRefreshMs > MIN_REFRESH_MS

    private fun refreshIfStale() {
        if (stale) refresh()
    }

    // ---- Live -------------------------------------------------------------------------------------------------

    /** Runs while [login] watches something: the drops topic, and a fresh inventory now and then. */
    private suspend fun follow(login: String) = coroutineScope {
        launch {
            while (true) {
                if (stale) read()
                delay(REFRESH_MS)
            }
        }
        val userId = directory.userOnceReachable(login)?.id
        if (userId == null) {
            DebugLog.warn(TAG, "Drop events: couldn't look up the web login's user ID")
            return@coroutineScope
        }
        hermes.topic(DropEvents.topic(userId), auth = true).collect { e ->
            when (e) {
                is HermesEvent.Message -> DropEvents.parse(e.type, e.payload)?.let { onEvent(it) }
                is HermesEvent.Refused -> DebugLog.warn(TAG, "Drop events refused by Twitch (${e.code.take(20)})")
                is HermesEvent.Subscribed -> DebugLog.log(TAG, "Drop events live")
            }
        }
    }

    private suspend fun onEvent(e: DropEvent) {
        when (e) {
            is DropEvent.Progress -> {
                progress.update { it + (e.dropId to e) }
                e.channelId?.let { ch -> channelSessions.update { it + (ch to DropSession(e.dropId, e.currentMinutes, e.requiredMinutes, ch)) } }
                if (inventory.value?.drop(e.dropId) == null) refreshIfStale()
            }
            is DropEvent.Claimable -> {
                DebugLog.log(TAG, "Drop earned (drop events)")
                instances.update { it + (e.dropId to e.instanceId) }
                val found = raw()?.drop(e.dropId) ?: run {
                    read()
                    raw()?.drop(e.dropId)
                }
                val channelId = e.channelId ?: playingChannelId()
                if (found == null) {
                    // Not in the inventory (yet): claim by the ID alone when allowed, and say so without a name.
                    if (prefs.current().autoClaim && tried.add(e.instanceId)) claimById(e.instanceId)
                    return
                }
                val (campaign, drop) = found
                // Twitch refuses the claim while the game account isn't linked: the link reminder asks instead.
                if (!campaign.canClaim) return
                if (prefs.current().autoClaim) {
                    claim(campaign, drop.copy(instanceId = drop.instanceId ?: e.instanceId), channelId)
                } else {
                    earned(campaign, drop, channelId)
                }
            }
        }
    }

    // ---- Claiming ---------------------------------------------------------------------------------------------

    /** Claims [drop] (from the window or the pop-up): its rewards go to the account. */
    fun claimNow(campaign: DropCampaign, drop: TimedDrop) {
        scope.launch { if (!claim(campaign, drop, playingChannelId(), byHand = true)) sayNotClaimed() }
    }

    /** Claims everything earned (the window's "Claim all"). */
    fun claimAll() {
        scope.launch {
            val channelId = playingChannelId()
            val failed = current()?.claimable.orEmpty().count { (c, d) -> !claim(c, d, channelId, byHand = true) }
            if (failed > 0) sayNotClaimed()
        }
    }

    /** A claim by hand failed: said once, whatever screen the button was on. */
    private suspend fun sayNotClaimed() = withContext(Dispatchers.Main) {
        Toast.makeText(context, AppTexts.get(R.string.drops_claim_failed), Toast.LENGTH_LONG).show()
    }

    /** Claims [drop]; false when Twitch didn't take the claim (a dropout, or its no). */
    private suspend fun claim(campaign: DropCampaign, drop: TimedDrop, channelId: String?, byHand: Boolean = false): Boolean {
        val instance = drop.instanceId ?: return true
        if (!campaign.canClaim) return true
        if (!tried.add(instance) && !byHand) return true
        // Claim all, auto-claim and the pop-up can ask at once: only one of them claims a drop.
        if (drop.id in _claiming.getAndUpdate { it + drop.id }) return true
        val result = try {
            catching { gql.claim(instance) }.getOrElse { DropClaimResult.Failed(it.javaClass.simpleName) }
        } finally {
            _claiming.update { it - drop.id }
        }
        DebugLog.log(TAG, "Drop claim: ${result.javaClass.simpleName}")
        when (result) {
            DropClaimResult.Claimed, DropClaimResult.AlreadyClaimed -> {
                claimedHere.update { it + drop.id }
                if (result == DropClaimResult.Claimed) tell(DropNote.Kind.Claimed, campaign, drop, channelId)
                refreshSoon()
            }
            DropClaimResult.IntegrityRequired -> tell(DropNote.Kind.ClaimOnTwitch, campaign, drop, channelId)
            is DropClaimResult.Failed -> {
                DebugLog.warn(TAG, "Drop claim failed: ${DebugLog.reason(result.reason)}")
                claimFailed(instance)
                if (!byHand) earned(campaign, drop, channelId)
            }
        }
        return result !is DropClaimResult.Failed
    }

    private suspend fun claimById(instanceId: String) {
        val result = catching { gql.claim(instanceId) }.getOrElse { DropClaimResult.Failed(it.javaClass.simpleName) }
        DebugLog.log(TAG, "Drop claim (not in the inventory): ${result.javaClass.simpleName}")
        if (result is DropClaimResult.Failed) claimFailed(instanceId)
        refreshSoon()
    }

    /** The claim of [instance] failed (a dropout, or Twitch's no): the next inventory read tries it again, a few times. */
    private fun claimFailed(instance: String) {
        if (claimFails.merge(instance, 1, Int::plus)!! < MAX_CLAIM_TRIES) tried.remove(instance)
    }

    /** Twitch starts the next drop a little after a claim: read again shortly, once for a burst of claims. */
    @Synchronized
    private fun refreshSoon() {
        if (pendingRefresh?.isActive == true) return
        pendingRefresh = scope.launch { delay(8_000); refresh() }
    }

    private suspend fun earned(campaign: DropCampaign, drop: TimedDrop, channelId: String?) {
        val instance = drop.instanceId
        if (instance != null && !announced.add(instance)) return
        tell(DropNote.Kind.Ready, campaign, drop, channelId)
    }

    // ---- Telling ----------------------------------------------------------------------------------------------

    private suspend fun tell(kind: DropNote.Kind, campaign: DropCampaign, drop: TimedDrop, channelId: String?) {
        val note = DropNote(
            id = "${kind.name}:${drop.id}",
            kind = kind,
            dropName = drop.name.ifBlank { drop.rewards.firstOrNull()?.name.orEmpty() },
            gameName = campaign.gameName,
            campaignName = campaign.name,
            imageUrl = drop.imageUrl,
            atMs = System.currentTimeMillis(),
            read = _open.value,
        )
        _notes.update { DropsState.add(it, note) }
        save()
        _finished.tryEmit(DropPopup(ChannelDrop(drop.id, campaign, drop, drop.requiredMinutes, drop.requiredMinutes), kind))
        val settings = prefs.current()
        if (settings.chatNotices && channelId != null) notices.tryEmit(channelId to chatNotice(note, channelId))
        if (settings.notify) notify(note)
    }

    private fun text(note: DropNote): String = context.getString(note.textRes, note.dropName)

    private fun chatNotice(note: DropNote, channelId: String): ChatEvent.Notice = ChatEvent.Notice(
        id = "uv-drop-${note.id}-${note.atMs}",
        kind = "uv-drop",
        text = text(note) + if (note.gameName.isNotBlank()) " · ${note.gameName}" else "",
        userMessage = null,
        info = NoticeInfo(
            NoticeCategory.OTHER,
            channelId = channelId,
            color = DROP_COLOR,
            timestamp = Instant.ofEpochMilli(note.atMs).toString(),
            params = mapOf("category" to "drop", "drop" to note.dropName),
        ),
    )

    private suspend fun notify(note: DropNote) {
        if (!canPostNotifications(context)) return
        if (notificationPrefs.current().inQuietHours()) {
            DebugLog.log(TAG, "Drop notification held back: quiet hours")
            return
        }
        ensureNotificationChannel(context, CHANNEL_ID, R.string.drops_channel)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val sub = listOf(note.gameName, note.campaignName).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(
            NOTIFICATION_TAG, note.id.hashCode(),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(text(note))
                .setContentText(sub)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private suspend fun playingChannelId(): String? {
        val playing = nowPlaying.channel.value ?: return null
        return runCatching { directory.user(playing.login)?.id }.getOrNull()
    }

    // ---- Account and storage ----------------------------------------------------------------------------------

    private suspend fun switchAccount(login: String?) {
        if (login == owner && login != null) return
        owner = login
        inventory.value = null
        progress.value = emptyMap()
        instances.value = emptyMap()
        claimedHere.value = emptySet()
        channelSessions.value = emptyMap()
        putOff.value = emptySet()
        tried.clear()
        announced.clear()
        claimFails.clear()
        lastRefreshMs = 0L
        val stored = withContext(Dispatchers.IO) {
            file.readOrSetAside { json.decodeFromString(Stored.serializer(), it) }
        }
        _notes.value = stored?.takeIf { login != null && it.owner == login }?.notes.orEmpty()
    }

    private fun save() {
        // Notes come from several threads: the list is taken and queued in one go, so an older one isn't written last.
        synchronized(file) {
            val snapshot = Stored(owner ?: return, _notes.value)
            scope.launch(writes) {
                runCatching {
                    // The one before may be another account's.
                    file.write(json.encodeToString(Stored.serializer(), snapshot), keepPrevious = false)
                }.onFailure { DebugLog.warn(TAG, "Drop notes not saved (${it.javaClass.simpleName})") }
            }
        }
    }

    companion object {
        private const val TAG = "drops"
        private const val FILE = "drops_notes.json"
        private const val CHANNEL_ID = "drops"
        private const val NOTIFICATION_TAG = "drop"
        const val ACTION_OPEN = "app.ultraviolet.OPEN_DROPS"
        /** Twitch's drops colour, for the chat card. */
        const val DROP_COLOR = "#00C7AC"
        private const val REFRESH_MS = 15 * 60_000L
        private const val MIN_REFRESH_MS = 60_000L
        /** Automatic claims of one drop before it is left to the viewer. */
        private const val MAX_CLAIM_TRIES = 5
    }
}

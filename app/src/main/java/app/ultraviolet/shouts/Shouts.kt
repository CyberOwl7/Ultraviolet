package app.ultraviolet.shouts

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.chat.notifyMessages
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.gql.GqlShouts
import app.ultraviolet.twitch.gql.ReceivedShout
import app.ultraviolet.twitch.gql.SentShout
import app.ultraviolet.twitch.gql.ShoutAccess
import app.ultraviolet.twitch.gql.ShoutGroup
import app.ultraviolet.twitch.gql.ShoutPage
import app.ultraviolet.twitch.gql.ShoutPart
import app.ultraviolet.twitch.gql.ShoutReactions
import app.ultraviolet.twitch.gql.ShoutResult
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getChannelClips
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

private val Context.shoutsStore by guardedDataStore("shouts")

/**
 * Twitch's Streamer Shouts ([GqlShouts]): the inbox of the ones received, and for streamers who have the feature
 * writing them and the ones sent. Twitch gives it to some accounts only and decides which, so everything about it
 * stays hidden until Twitch's own answer ([access]) says this account has it; without a twitch.tv web login, or when
 * Twitch doesn't answer, it stays hidden too. While the app is open or plays, the viewer's own topic on Hermes says
 * when a Shout comes in. Settings › Chat can turn all of it off: then nothing shows and Twitch isn't asked.
 *
 * All state is changed on the main thread. Nothing is kept on the phone: Twitch keeps Shouts for good.
 */
@Singleton
class Shouts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val gql: GqlShouts,
    private val helix: HelixClient,
    private val hermes: HermesClient,
    private val nowPlaying: NowPlaying,
    @AppScope scope: CoroutineScope,
) {
    /** The Shouts window's pages. */
    enum class Page { Received, Sent, Compose }

    /** A list of Shouts, newest first, as far as it was read. */
    data class Feed<T>(
        val shouts: List<T> = emptyList(),
        val olderCursor: String? = null,
        val loading: Boolean = false,
        val loaded: Boolean = false,
        val failed: Boolean = false,
    )

    /** What a streamer is writing. It outlives the window, until it is sent. */
    data class Draft(val group: String? = null, val text: String = "", val clip: Clip? = null)

    private val scope = CoroutineScope(scope.coroutineContext + Dispatchers.Main)

    private val enabledKey = booleanPreferencesKey("enabled")
    /** Settings › Chat › "Shouts", on by default. */
    val enabled: Flow<Boolean> = context.shoutsStore.data.map { it[enabledKey] ?: true }.distinctUntilChanged()

    suspend fun setEnabled(on: Boolean) = context.shoutsStore.edit { it[enabledKey] = on }

    private val _access = MutableStateFlow<ShoutAccess?>(null)
    /** What Twitch lets this account do; null while unknown. See [shown]. */
    val access: StateFlow<ShoutAccess?> = _access.asStateFlow()

    private val _page = MutableStateFlow<Page?>(null)
    /** The window's page; null: closed. */
    val page: StateFlow<Page?> = _page.asStateFlow()

    private val _received = MutableStateFlow(Feed<ReceivedShout>())
    val received: StateFlow<Feed<ReceivedShout>> = _received.asStateFlow()

    private val _sent = MutableStateFlow(Feed<SentShout>())
    val sent: StateFlow<Feed<SentShout>> = _sent.asStateFlow()

    private val _groups = MutableStateFlow(Feed<ShoutGroup>())
    /** The viewer groups Twitch built from the last streams. */
    val groups: StateFlow<Feed<ShoutGroup>> = _groups.asStateFlow()

    private val _clips = MutableStateFlow<List<Clip>?>(null)
    /** The channel's own clips to attach; null while they load, empty when there are none (or they couldn't be read). */
    val clips: StateFlow<List<Clip>?> = _clips.asStateFlow()

    private val _reactions = MutableStateFlow<Map<String, ShoutReactions>>(emptyMap())
    /** Shout ID → its reactions, for the ones shown so far. */
    val reactions: StateFlow<Map<String, ShoutReactions>> = _reactions.asStateFlow()

    private val _draft = MutableStateFlow(Draft())
    val draft: StateFlow<Draft> = _draft.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    /** What came of the last thing done here, for a line in the window. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** The account all of the above belongs to. */
    private var ownerId: String? = null
    private var checkedAtMs = 0L
    /** A tapped notification started the app: the inbox opens once Twitch has said what this account has. */
    private var openWhenReady = false
    private val markedRead = HashSet<String>()
    /** Shouts with a reaction, claim or delete under way: a second tap waits for its answer. */
    private val busy = HashSet<String>()

    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch {
            combine(
                session.state,
                webLogin.login,
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow,
                nowPlaying.channel,
                enabled,
            ) { state, web, life, playing, on ->
                if (!on || state is SessionState.LoggedOut) openWhenReady = false
                val me = (state as? SessionState.LoggedIn)?.account?.userId?.takeIf { web != null && on }
                me to (life.isAtLeast(Lifecycle.State.STARTED) || playing != null)
            }.distinctUntilChanged().collectLatest { (me, active) ->
                if (me != ownerId) reset(me)
                if (me != null && active) follow(me)
            }
        }
    }

    /** Asks Twitch what [me] may do, and listens for new Shouts. */
    private suspend fun follow(me: String) = coroutineScope {
        launch {
            while (true) {
                val wait = checkedAtMs + CHECK_EVERY_MS - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                if (!check(me)) delay(RETRY_MS)
            }
        }
        hermes.topic(GqlShouts.topic(me), auth = true).collect { e ->
            if (e is HermesEvent.Message) GqlShouts.unreadIn(e.payload)?.let { arrived(me, it) }
        }
    }

    private suspend fun check(me: String): Boolean {
        val result = gql.access()
        if (ownerId != me) return true
        return when (result) {
            is ShoutResult.Ok -> {
                checkedAtMs = System.currentTimeMillis()
                // The twitch.tv login can be another account's than the app's: its Shouts are nobody's business here.
                val mine = result.value.takeIf { it.viewerId == me }
                if (shown(mine) != shown(_access.value)) DebugLog.log(TAG, "Shouts: inbox ${mine?.hasReceived}, sending ${mine?.canSend}")
                _access.value = mine
                if (openWhenReady) {
                    openWhenReady = false
                    if (shown(mine)) open(Page.Received)
                }
                true
            }
            else -> {
                openWhenReady = false // not minutes later, over something else
                DebugLog.warn(TAG, "Shouts not available (${result.javaClass.simpleName})")
                false
            }
        }
    }

    /** Twitch says the inbox has [unread] unread Shouts now. */
    private suspend fun arrived(me: String, unread: Int) {
        val before = _access.value
        if (before == null) {
            // The first Shout ever, or it came before Twitch's first answer: ask what this account has now.
            check(me)
        } else {
            _access.value = before.copy(unread = unread, hasReceived = before.hasReceived || unread > 0)
        }
        if (_access.value == null || unread <= (before?.unread ?: 0)) return
        loadReceived()
        if (_page.value == Page.Received && appOnScreen()) return markInboxSeen()
        val newest = _received.value.shouts.firstOrNull { !it.seen } ?: return
        if (canPostNotifications(context)) notify(newest, unread)
    }

    private fun notify(shout: ReceivedShout, unread: Int) = notifyMessages(
        context, CHANNEL_ID, R.string.shouts_title, NOTIFICATION_TAG, NOTIFICATION_ID,
        title = context.getString(R.string.shouts_from, shout.fromName),
        lines = listOf(plainText(shout.body)),
        count = unread,
        open = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
    )

    /** A notification was tapped: MainActivity passes its intent here. */
    fun handle(intent: Intent?) {
        if (intent?.action != ACTION_OPEN) return
        if (_access.value != null) open(Page.Received) else openWhenReady = true
    }

    // ---- The window -------------------------------------------------------------------------------------------

    fun open(page: Page) {
        _notice.value = null
        _page.value = page
        when (page) {
            Page.Received -> {
                scope.launch { loadReceived() }
                markInboxSeen()
            }
            Page.Sent -> {
                scope.launch { loadSent() }
                refreshGroups()
            }
            Page.Compose -> {
                refreshGroups()
                if (_clips.value.isNullOrEmpty()) scope.launch { loadClips() }
            }
        }
    }

    fun close() { _page.value = null }

    private fun markInboxSeen() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
        val a = _access.value ?: return
        if (a.unread == 0) return
        _access.value = a.copy(unread = 0)
        scope.launch { gql.markBadgeSeen() }
    }

    private suspend fun loadReceived(older: Boolean = false) = load(_received, older, ReceivedShout::id) { gql.received(it) }
    private suspend fun loadSent(older: Boolean = false) = load(_sent, older, SentShout::id) { gql.sent(it) }

    fun loadOlder(page: Page) {
        scope.launch { if (page == Page.Received) loadReceived(older = true) else loadSent(older = true) }
    }

    private suspend fun <T> load(feed: MutableStateFlow<Feed<T>>, older: Boolean, id: (T) -> String, read: suspend (cursor: String?) -> ShoutResult<ShoutPage<T>>) {
        val me = ownerId ?: return
        val now = feed.value
        if (now.loading || (older && now.olderCursor == null)) return
        feed.value = now.copy(loading = true, failed = false)
        val result = read(now.olderCursor.takeIf { older })
        if (ownerId != me) return
        feed.update {
            if (result !is ShoutResult.Ok) it.copy(loading = false, failed = true)
            else Feed(((if (older) it.shouts else emptyList()) + result.value.shouts).distinctBy(id), result.value.olderCursor, loaded = true)
        }
    }

    /** Which groups a Shout can go to now (for the window and the stream manager's card). */
    fun refreshGroups() {
        val me = ownerId ?: return
        if (_access.value?.canSend != true || _groups.value.loading) return
        _groups.update { it.copy(loading = true, failed = false) }
        scope.launch {
            val result = gql.groups()
            if (ownerId != me) return@launch
            _groups.update { if (result is ShoutResult.Ok) Feed(result.value, loaded = true) else it.copy(loading = false, failed = true) }
        }
    }

    /** The most viewed clips of the last month, or of all time when there are none. */
    private suspend fun loadClips() {
        val me = ownerId ?: return
        _clips.value = null
        val found = catching {
            val month = Instant.now().minus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString()
            helix.getChannelClips(me, startedAt = month).data.ifEmpty { helix.getChannelClips(me).data }
        }.getOrDefault(emptyList())
        if (ownerId == me) _clips.value = found
    }

    // ---- What viewers do --------------------------------------------------------------------------------------

    /** This received Shout is on screen: Twitch hears it was read (once), and its reactions are read. */
    fun shownOnScreen(shout: ReceivedShout) {
        if (!shout.seen && markedRead.add(shout.id)) scope.launch { gql.markRead(shout.id) }
        if (shout.id !in _reactions.value) scope.launch { loadReactions(shout) }
    }

    private suspend fun loadReactions(shout: ReceivedShout) {
        val me = ownerId
        val result = gql.reactions(shout.id, shout.fromId)
        if (ownerId == me && result is ShoutResult.Ok) _reactions.update { it + (shout.id to result.value) }
    }

    fun react(shout: ReceivedShout, type: String) = act(shout.id) {
        val before = _reactions.value[shout.id] ?: return@act true
        val on = type !in before.mine
        _reactions.update { it + (shout.id to toggled(before, type)) }
        val ok = gql.react(shout.id, shout.fromId, type, on) is ShoutResult.Ok
        // Twitch may allow one reaction per Shout or several: its own count afterwards tells.
        if (ok) loadReactions(shout) else _reactions.update { it + (shout.id to before) }
        ok
    }

    fun claimBonus(shout: ReceivedShout) = act(shout.id) {
        (gql.claimBonus(shout.id) is ShoutResult.Ok).also { ok ->
            if (ok) _received.update { f ->
                f.copy(shouts = f.shouts.map { if (it.id == shout.id) it.copy(bonus = it.bonus?.copy(claimed = true)) else it })
            }
        }
    }

    fun delete(shout: ReceivedShout) = act(shout.id) {
        (gql.deleteReceived(shout.id) is ShoutResult.Ok).also { ok ->
            if (ok) _received.update { f -> f.copy(shouts = f.shouts.filterNot { it.id == shout.id }) }
        }
    }

    fun delete(shout: SentShout) = act(shout.id) {
        (gql.deleteSent(shout.id) is ShoutResult.Ok).also { ok ->
            if (ok) _sent.update { f -> f.copy(shouts = f.shouts.filterNot { it.id == shout.id }) }
        }
    }

    /** Runs [action] unless one runs for this Shout already; when it says it didn't work, so does the window. */
    private fun act(id: String, action: suspend () -> Boolean) {
        if (!busy.add(id)) return
        _notice.value = null
        val me = ownerId
        scope.launch {
            val ok = try { action() } finally { busy.remove(id) }
            if (!ok && ownerId == me) _notice.value = context.getString(R.string.shouts_action_failed)
        }
    }

    // ---- What streamers do ------------------------------------------------------------------------------------

    fun edit(draft: Draft) {
        _notice.value = null
        _draft.value = draft.copy(text = draft.text.take(GqlShouts.MAX_LENGTH))
    }

    /** Sends the draft to its group. The draft stays when it didn't go out. */
    fun send() {
        val me = ownerId ?: return
        val d = _draft.value
        val group = d.group ?: return
        if (d.text.isBlank() || _sending.value) return
        _sending.value = true
        _notice.value = null
        scope.launch {
            val result = gql.sendShout(group, d.text.trim(), d.clip?.id)
            if (ownerId != me) return@launch
            _sending.value = false
            if (result !is ShoutResult.Ok) {
                DebugLog.warn(TAG, "Shout not sent (${(result as? ShoutResult.Refused)?.code ?: result.javaClass.simpleName})")
                _notice.value = context.getString(problem(result))
                return@launch
            }
            _draft.value = Draft()
            _groups.update { f -> f.copy(shouts = f.shouts.map { if (it.type == group) it.copy(canSend = false, lastSentAtMs = System.currentTimeMillis()) else it }) }
            if (_page.value == Page.Compose) _page.value = Page.Sent
            _notice.value = context.resources.getQuantityString(R.plurals.shouts_sent_to, result.value, result.value)
            loadSent()
        }
    }

    private fun reset(me: String?) {
        ownerId = me
        checkedAtMs = 0L
        markedRead.clear()
        _access.value = null
        _page.value = null
        _received.value = Feed()
        _sent.value = Feed()
        _groups.value = Feed()
        _clips.value = null
        _reactions.value = emptyMap()
        _draft.value = Draft()
        _sending.value = false
        _notice.value = null
        // Not at the start of the app: its notification may be the way in.
        if (me == null && session.state.value !is SessionState.Loading) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
        }
    }

    companion object {
        private const val TAG = "shouts"
        private const val CHANNEL_ID = "shouts"
        private const val NOTIFICATION_TAG = "shout"
        private const val NOTIFICATION_ID = 1
        const val ACTION_OPEN = "app.ultraviolet.OPEN_SHOUTS"
        /** Twitch adds accounts to the feature over time, and takes some out. */
        private const val CHECK_EVERY_MS = 30 * 60_000L
        private const val RETRY_MS = 5 * 60_000L

        /** Whether anything about Shouts shows: as on twitch.tv, only for who can send them or has got one. */
        fun shown(access: ShoutAccess?): Boolean = access != null && (access.canSend || access.hasReceived)

        /** [r] with the account's reaction [type] added, or taken back. */
        internal fun toggled(r: ShoutReactions, type: String): ShoutReactions {
            val on = type !in r.mine
            val count = (r.counts[type] ?: 0) + if (on) 1 else -1
            return r.copy(
                counts = if (count > 0) r.counts + (type to count) else r.counts - type,
                mine = if (on) r.mine + type else r.mine - type,
            )
        }

        fun plainText(body: List<ShoutPart>): String = body.joinToString("") {
            when (it) {
                is ShoutPart.Text -> it.text
                is ShoutPart.Emote -> it.code
            }
        }

        /** Why a Shout wasn't sent. */
        @StringRes
        internal fun problem(result: ShoutResult<*>): Int = when (result) {
            is ShoutResult.Refused -> when (result.code) {
                "AUTOMOD_REJECTED" -> R.string.shouts_error_automod
                "NOT_ELIGIBLE" -> R.string.shouts_error_not_eligible
                "EMPTY_COHORT" -> R.string.shouts_error_empty_group
                "RATE_LIMITED" -> R.string.shouts_error_rate
                "CHANNEL_RESTRICTED" -> R.string.shouts_error_restricted
                "INVALID_CLIP" -> R.string.shouts_error_clip
                "CONTAINS_LINK" -> R.string.shouts_error_link
                else -> R.string.shouts_error_other
            }
            ShoutResult.NoWebLogin -> R.string.shouts_error_login
            ShoutResult.NeedsIntegrity -> R.string.shouts_error_integrity
            // The connection may have broken after Twitch took it.
            else -> R.string.shouts_error_unknown
        }
    }
}

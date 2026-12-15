package app.ultraviolet.whispers

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.WhisperEvents
import app.ultraviolet.twitch.helix.sendWhisper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's whispers: received ones from EventSub (`user.whisper.message`, while the app is open or something plays,
 * i.e. while its process runs anyway) and sent ones through Helix. Twitch has no API for whisper history, so the
 * conversations are kept on the phone only ([FILE], per account), the newest [MAX_CONVERSATIONS] with their last
 * [MAX_MESSAGES] lines. A whisper for a conversation that isn't open on screen posts a notification.
 */
@Singleton
class Whispers @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val helix: HelixClient,
    private val eventSub: EventSubClient,
    private val nowPlaying: NowPlaying,
    @AppScope private val scope: CoroutineScope,
) {
    @Serializable
    data class Line(val fromMe: Boolean, val text: String, val atMs: Long)

    @Serializable
    data class Conversation(
        val userId: String,
        val login: String,
        val displayName: String,
        val lines: List<Line> = emptyList(),
        val unread: Int = 0,
    ) {
        val lastAtMs: Long get() = lines.lastOrNull()?.atMs ?: 0L
    }

    @Serializable
    private data class Stored(val ownerId: String, val conversations: List<Conversation>)

    private val json = Json { ignoreUnknownKeys = true }
    private val file = File(context.filesDir, FILE)
    private var ownerId: String? = null
    /** The conversations on the phone have been read (MainActivity can pass a tapped notification before that). */
    private var loaded = false
    /** A notification's conversation tapped before [loaded]: opened once the conversations are read. */
    private var pendingOpen: String? = null

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    /** Newest first. */
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    val unread: kotlinx.coroutines.flow.Flow<Int> = conversations.map { c -> c.sumOf { it.unread } }.distinctUntilChanged()

    /** The conversation open on screen (its user ID): its whispers are read as they come. */
    @Volatile var openConversation: String? = null

    private val _ui = MutableStateFlow<String?>(null)
    /** The whispers window: null closed, "" the list, else a conversation's user ID. */
    val ui: StateFlow<String?> = _ui.asStateFlow()

    fun openList() { _ui.value = "" }
    fun close() { _ui.value = null }

    /** Opens the conversation with this user (a new one if there is none yet). */
    fun openWith(userId: String, login: String, displayName: String) {
        _conversations.update { list ->
            if (list.any { it.userId == userId }) list else listOf(Conversation(userId, login, displayName)) + list
        }
        _ui.value = userId
    }

    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch(Dispatchers.Main) {
            combine(
                session.state,
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow,
                nowPlaying.channel,
            ) { state, life, playing ->
                val me = (state as? SessionState.LoggedIn)?.account?.userId
                me?.takeIf { life.isAtLeast(Lifecycle.State.STARTED) || playing != null }
            }.distinctUntilChanged().collectLatest { me ->
                val account = (session.state.value as? SessionState.LoggedIn)?.account?.userId
                if (account != ownerId) load(account)
                me ?: return@collectLatest
                eventSub.subscribe(listOf(WhisperEvents.spec(me))).collect { e ->
                    when (e) {
                        is EventSubEvent.Notification -> WhisperEvents.parse(e.message.event)?.let { received(it) }
                        is EventSubEvent.Failed -> DebugLog.warn("whispers", "Couldn't listen for whispers")
                        else -> Unit
                    }
                }
            }
        }
    }

    /** Sends [text] to [userId]; null when sent, else Twitch's reason. */
    suspend fun send(userId: String, text: String): String? {
        val me = session.account?.userId ?: return context.getString(R.string.whispers_not_logged_in)
        val result = catching { helix.sendWhisper(me, userId, text) }
        result.exceptionOrNull()?.let { e ->
            DebugLog.warn("whispers", "Whisper not sent (${e.javaClass.simpleName})")
            return e.message?.substringAfter(": ", "")?.ifBlank { null } ?: context.getString(R.string.whispers_send_failed)
        }
        add(userId, null, null, Line(fromMe = true, text = text, atMs = System.currentTimeMillis()), unread = false)
        return null
    }

    fun markRead(userId: String) {
        if (_conversations.value.none { it.userId == userId && it.unread > 0 }) return
        _conversations.update { list -> list.map { if (it.userId == userId) it.copy(unread = 0) else it } }
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, userId.hashCode())
        save()
    }

    fun delete(userId: String) {
        _conversations.update { list -> list.filterNot { it.userId == userId } }
        save()
    }

    private fun received(w: app.ultraviolet.twitch.helix.Whisper) {
        val reading = openConversation == w.fromId && ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        add(w.fromId, w.fromLogin, w.fromName, Line(fromMe = false, text = w.text, atMs = System.currentTimeMillis()), unread = !reading)
        if (!reading) notify(w.fromId)
    }

    private fun add(userId: String, login: String?, name: String?, line: Line, unread: Boolean) {
        _conversations.update { list ->
            val old = list.firstOrNull { it.userId == userId }
            val c = (old ?: Conversation(userId, login.orEmpty(), name ?: login.orEmpty())).let {
                it.copy(
                    login = login?.ifBlank { null } ?: it.login,
                    displayName = name?.ifBlank { null } ?: it.displayName,
                    lines = (it.lines + line).takeLast(MAX_MESSAGES),
                    unread = if (unread) it.unread + 1 else it.unread,
                )
            }
            (listOf(c) + list.filterNot { it.userId == userId }).take(MAX_CONVERSATIONS)
        }
        save()
    }

    private fun notify(userId: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val c = _conversations.value.firstOrNull { it.userId == userId } ?: return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.whispers_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        val recent = c.lines.takeLast(c.unread.coerceIn(1, 5)).filterNot { it.fromMe }
        val style = NotificationCompat.InboxStyle()
        recent.forEach { style.addLine(it.text) }
        val open = PendingIntent.getActivity(
            context, userId.hashCode(),
            Intent(context, MainActivity::class.java).setAction(ACTION_OPEN).putExtra(EXTRA_USER_ID, userId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(
            NOTIFICATION_TAG, userId.hashCode(),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.whispers_from, c.displayName))
                .setContentText(recent.lastOrNull()?.text.orEmpty())
                .setStyle(style)
                .setNumber(c.unread)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** A notification was tapped: MainActivity passes its intent here. */
    fun handle(intent: Intent?) {
        if (intent?.action != ACTION_OPEN) return
        val id = intent.getStringExtra(EXTRA_USER_ID) ?: return
        // A cold start from the notification: the conversations aren't read yet; open this one once they are.
        if (!loaded) pendingOpen = id
        open(id)
    }

    private fun open(userId: String) {
        val c = _conversations.value.firstOrNull { it.userId == userId }
        if (c != null) openWith(c.userId, c.login, c.displayName) else openList()
    }

    private suspend fun load(account: String?) {
        ownerId = account
        val stored = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString(Stored.serializer(), file.readText()) }.getOrNull()
        }
        _conversations.value = stored?.takeIf { account != null && it.ownerId == account }?.conversations.orEmpty()
        if (account == null) return
        loaded = true
        pendingOpen?.let { id ->
            pendingOpen = null
            // Still on the list that opened meanwhile: go on to the conversation tapped.
            if (_ui.value == "") open(id)
        }
    }

    private fun save() {
        val owner = ownerId ?: return
        val snapshot = Stored(owner, _conversations.value)
        // One write at a time, in order (two at once could interleave in the file and lose every conversation),
        // through a temporary file, so a kill halfway leaves the last whole save.
        scope.launch(writes) {
            runCatching {
                val tmp = File(file.parentFile, "$FILE.tmp")
                tmp.writeText(json.encodeToString(Stored.serializer(), snapshot))
                if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
            }.onFailure { DebugLog.warn("whispers", "Whispers not saved (${it.javaClass.simpleName})") }
        }
    }

    private val writes = Dispatchers.IO.limitedParallelism(1)

    companion object {
        private const val FILE = "whispers.json"
        private const val CHANNEL_ID = "whispers"
        private const val NOTIFICATION_TAG = "whisper"
        const val ACTION_OPEN = "app.ultraviolet.OPEN_WHISPER"
        const val EXTRA_USER_ID = "user_id"
        private const val MAX_CONVERSATIONS = 50
        private const val MAX_MESSAGES = 200
    }
}

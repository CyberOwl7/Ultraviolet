package app.ultraviolet.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.PronounsApi
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

private val Context.pronounsStore by preferencesDataStore("pronouns")

/**
 * Chatters' pronouns (Settings › Chat › Pronouns, on by default), shown on their user card; before their name in
 * chat too only with "Pronouns in chat" (off by default, to keep chat as it was). Asked once per chatter while the app runs (at most [CACHE] remembered, 4 requests at a time); a chatter
 * without any, or a failed request, shows nothing. Only the login goes to the service.
 */
@Singleton
class Pronouns @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: PronounsApi,
    @AppScope private val scope: CoroutineScope,
) {
    private val key = booleanPreferencesKey("show")
    private val inChatKey = booleanPreferencesKey("in_chat")

    // The settings as snapshot state: every chat line reads them, without a flow to collect for each.
    var enabled by mutableStateOf(true)
        private set
    /** Also before names in chat (needs [enabled]); off by default. */
    var inChat by mutableStateOf(false)
        private set

    init {
        // On the main thread: a chat line may be the first to ask for this object, and state it makes while it is
        // composed must not be written elsewhere before that is done.
        scope.launch(Dispatchers.Main) {
            context.pronounsStore.data.collect {
                enabled = it[key] ?: true
                inChat = it[inChatKey] ?: false
            }
        }
    }

    /**
     * Login (lowercase) -> how their pronouns read; "" for none, or while they are asked for. Snapshot state: chat
     * lines redraw as answers come.
     */
    private val known = mutableStateMapOf<String, String>()
    private val gate = Semaphore(4)
    private val listLock = Mutex()
    @Volatile private var list: Map<String, PronounsApi.Pronoun>? = null

    suspend fun setEnabled(on: Boolean) {
        context.pronounsStore.edit { it[key] = on }
    }

    suspend fun setInChat(on: Boolean) {
        context.pronounsStore.edit { it[inChatKey] = on }
    }

    /** What [login]'s pronouns read as, once known ("He/Him"); null while unknown, off, or none set. */
    fun of(login: String): String? = if (enabled) known[login.lowercase()]?.ifEmpty { null } else null

    /** Asks for [login]'s pronouns once (while the app runs), if shown at all. Main thread. */
    fun request(login: String) {
        val id = login.lowercase()
        if (!enabled || id.isBlank() || id in known) return
        if (known.size >= CACHE) known.keys.firstOrNull()?.let { known.remove(it) }
        known[id] = ""
        scope.launch {
            catching {
                gate.withPermit {
                    val ids = api.of(id) ?: return@withPermit ""
                    PronounsApi.display(ids, pronounList()).orEmpty()
                }
            }.onSuccess { known[id] = it }.onFailure {
                DebugLog.warn(TAG, "Pronouns not available (${it.javaClass.simpleName})")
                known.remove(id) // asked again the next time they're seen
            }
        }
    }

    private suspend fun pronounList(): Map<String, PronounsApi.Pronoun> =
        list ?: listLock.withLock { list ?: api.all().also { list = it } }

    private companion object {
        const val TAG = "chat"
        const val CACHE = 3000
    }
}

@Module
@InstallIn(SingletonComponent::class)
object PronounsModule {
    @Provides @Singleton
    fun pronounsApi(http: OkHttpClient) = PronounsApi(http)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface PronounsEntryPoint {
    fun pronouns(): Pronouns
}

@Composable
fun rememberPronouns(): Pronouns {
    val context = LocalContext.current.applicationContext
    return remember(context) { EntryPointAccessors.fromApplication(context, PronounsEntryPoint::class.java).pronouns() }
}

/** [login]'s pronouns for drawing (asked for the first time it's drawn); null: none (yet), or turned off. */
@Composable
fun pronounsOf(login: String): String? {
    val pronouns = rememberPronouns()
    LaunchedEffect(login) { pronouns.request(login) }
    // Derived, so an answer about someone else (many come one by one in a busy chat) doesn't redraw this line.
    return remember(login) { derivedStateOf { pronouns.of(login) } }.value
}

/** [login]'s pronouns for a chat line: null unless "Pronouns in chat" is on (then as [pronounsOf]). */
@Composable
fun chatPronounsOf(login: String): String? = if (rememberPronouns().inChat) pronounsOf(login) else null

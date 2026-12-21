package app.ultraviolet.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.chat.PronounsApi
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val enabledFlow: Flow<Boolean> = context.pronounsStore.data.map { it[key] ?: true }.distinctUntilChanged()
    val enabled: StateFlow<Boolean> = enabledFlow.stateIn(scope, SharingStarted.Eagerly, true)
    private val inChatKey = booleanPreferencesKey("in_chat")
    /** Also before names in chat (needs [enabled]); off by default. */
    val inChat: StateFlow<Boolean> = context.pronounsStore.data.map { it[inChatKey] ?: false }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Login (lowercase) -> how their pronouns read; "" for none. Snapshot state: chat lines redraw as answers come. */
    private val known = mutableStateMapOf<String, String>()
    private val asked = LinkedHashSet<String>()
    private val askedLock = Any()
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
    fun of(login: String): String? = if (enabled.value) known[login.lowercase()]?.ifEmpty { null } else null

    /** Asks for [login]'s pronouns once (while the app runs), if shown at all. */
    fun request(login: String) {
        if (!enabled.value || login.isBlank()) return
        val id = login.lowercase()
        synchronized(askedLock) {
            if (!asked.add(id)) return
            if (asked.size > CACHE) asked.iterator().let { it.next(); it.remove() }
        }
        scope.launch {
            try {
                val text = gate.withPermit {
                    val ids = api.of(id) ?: return@withPermit ""
                    PronounsApi.display(ids, pronounList()).orEmpty()
                }
                known[id] = text
                if (known.size > CACHE) known.keys.firstOrNull()?.let { known.remove(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.warn(TAG, "Pronouns not available (${e.javaClass.simpleName})")
                synchronized(askedLock) { asked.remove(id) } // asked again the next time they're seen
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
    return pronouns.of(login)
}

/** [login]'s pronouns for a chat line: null unless "Pronouns in chat" is on (then asked like [pronounsOf]). */
@Composable
fun chatPronounsOf(login: String): String? {
    val pronouns = rememberPronouns()
    val inChat by pronouns.inChat.collectAsStateWithLifecycle()
    if (!inChat) return null
    LaunchedEffect(login) { pronouns.request(login) }
    return pronouns.of(login)
}

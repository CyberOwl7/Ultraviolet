package app.ultraviolet.translate

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatMessage
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Locale
import javax.inject.Singleton

private val Context.translateStore by guardedDataStore("translate")

/** What stands under a message after *Translate*. */
@Immutable
sealed interface Translation {
    data object Working : Translation
    /** [from]'s files aren't on the phone yet: [bytes] to download, once the user says so. */
    data class Needs(val from: String, val bytes: Long) : Translation
    /** Being downloaded: see [ChatTranslator.progress]. */
    data class Downloading(val from: String) : Translation
    data class Done(val from: String, val text: String) : Translation
    /** It is in the user's language already, as far as can be told. */
    data class Same(val language: String) : Translation
    /** The language can't be told: the user has to say. */
    data object Unknown : Translation
    /** [download]: the language files didn't come; else the translation itself failed. */
    data class Failed(val download: Boolean) : Translation
}

/**
 * Translates chat messages under the message itself, on the phone ([TranslateEngine]), each when the user asks. A language is
 * downloaded once, after a tap that says how big it is. What was translated is kept while the app runs (at most [KEPT]
 * messages), so it is still there after scrolling away or leaving the channel.
 */
class ChatTranslator(
    private val store: DataStore<Preferences>,
    private val engine: Translator,
    /** Reading the list of languages takes a moment: made with the first use, off the main thread. */
    files: () -> LanguageFiles,
    private val scope: CoroutineScope,
    private val main: CoroutineDispatcher = Dispatchers.Main,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val files by lazy(files)
    private val inChatKey = booleanPreferencesKey("in_chat")
    private val targetKey = stringPreferencesKey("target")

    // The settings as snapshot state, as Pronouns does. Written on the main thread only, as everything below but [received].
    /** *Translate* shows the translation in chat; off: it opens a translation app. */
    var inChat by mutableStateOf(true)
        private set
    /** The language chosen to translate to; null: the app's own. */
    var chosenTarget by mutableStateOf<String?>(null)
        private set

    init {
        scope.launch(main) {
            store.data.collect {
                inChat = it[inChatKey] ?: true
                chosenTarget = it[targetKey]
            }
        }
    }

    private class Asked(val text: String, val stream: String?, val from: String?, val target: String)

    private val asked = LinkedHashMap<String, Asked>()
    private val shown = mutableStateMapOf<String, Translation>()
    private val downloads = HashMap<String, Job>()
    /** Language pair -> bytes received, while it is downloaded. */
    private val received = mutableStateMapOf<String, Long>()

    suspend fun setInChat(on: Boolean) {
        store.edit { it[inChatKey] = on }
    }

    suspend fun setTarget(language: String?) {
        store.edit { if (language == null) it.remove(targetKey) else it[targetKey] = language }
    }

    /** What stands under message [id]; null: nothing. */
    fun of(id: String): Translation? = shown[id]

    /** Translates [m]; [from]: the language, when the user says which it is. Main thread. */
    fun translate(m: ChatMessage, stream: String?, from: String? = null) {
        val text = Languages.wordsOf(m)
        if (text.isEmpty()) return
        val ask = Asked(text, stream, from, target())
        asked.remove(m.id)
        asked[m.id] = ask
        while (asked.size > KEPT) hide(asked.keys.first())
        run(m.id, ask)
    }

    fun hide(id: String) {
        asked.remove(id)
        shown.remove(id)
    }

    /** The language the app is in, as the language files name it. */
    fun appLanguage(): String = Languages.of(Locale.getDefault().toLanguageTag())

    private fun target(): String = chosenTarget ?: appLanguage()

    private fun run(id: String, ask: Asked) {
        shown[id] = Translation.Working
        scope.launch(main) {
            val result = catching { resultOf(ask) }.getOrElse {
                DebugLog.warn(TAG, "Not translated: $it")
                Translation.Failed(download = false)
            }
            // Hidden, or asked again in another language meanwhile.
            if (asked[id] === ask) shown[id] = result
        }
    }

    private suspend fun resultOf(ask: Asked): Translation {
        val list = withContext(io) { files.list }
        val from = ask.from
            ?: Languages.guess(ask.text, engine.detect(ask.text), list.target(ask.target), ask.stream, list.sources)
            ?: return Translation.Unknown
        val route = list.route(from, ask.target) ?: return Translation.Unknown
        if (route.isEmpty()) return Translation.Same(from)
        val installed = withContext(io) { route.map { files.installed(it) } }
        val missing = route.filterIndexed { i, _ -> installed[i] == null }
        if (missing.isEmpty()) return Translation.Done(from, engine.translate(ask.text, installed.filterNotNull()))
        return if (missing.any { it in downloads }) Translation.Downloading(from) else Translation.Needs(from, missing.sumOf(list::size))
    }

    /** Downloads what message [id] needs, then translates it and all others that waited for the same. Main thread. */
    fun download(id: String) {
        val ask = asked[id] ?: return
        val from = (shown[id] as? Translation.Needs)?.from ?: return
        val route = files.list.route(from, ask.target) ?: return
        shown[id] = Translation.Downloading(from)
        scope.launch(main) {
            val jobs = route.map { pair -> downloads.getOrPut(pair) { scope.launch(main) { get(pair) } } }
            jobs.forEach { it.join() }
            // One that failed has said so already.
            asked.entries.filter { (other, what) ->
                val waits = when (val it = shown[other]) {
                    is Translation.Downloading -> it.from
                    is Translation.Needs -> it.from
                    else -> null
                }
                waits != null && files.list.route(waits, what.target).orEmpty().any { it in route }
            }.forEach { (other, what) -> run(other, what) }
        }
    }

    private suspend fun get(pair: String) {
        received[pair] = 0
        catching {
            var got = 0L
            var told = 0L
            files.download(pair) {
                got += it
                // Every percent or so: more often would only redraw the line for nothing.
                if (got - told >= STEP) {
                    told = got
                    received[pair] = got
                }
            }
        }.onFailure { e ->
            DebugLog.warn(TAG, "Language files $pair not downloaded: $e")
            for ((id, ask) in asked) {
                val from = (shown[id] as? Translation.Downloading)?.from ?: continue
                if (pair in files.list.route(from, ask.target).orEmpty()) shown[id] = Translation.Failed(download = true)
            }
        }
        downloads.remove(pair)
        received.remove(pair)
    }

    /** How far the download for message [id] is, 0 to 1. */
    fun progress(id: String): Float {
        val from = (shown[id] as? Translation.Downloading)?.from ?: return 0f
        val route = files.list.route(from, asked[id]?.target ?: return 0f).orEmpty()
        // One that isn't being received is there already, or waits for its turn.
        val sizes = route.filter { it in received }.ifEmpty { return 0f }
        return (sizes.sumOf { received[it] ?: 0L }.toFloat() / sizes.sumOf { files.list.size(it) }).coerceIn(0f, 1f)
    }

    /** All languages, for the lists to choose from; reads a file the first time. */
    suspend fun languages(): LanguageList = withContext(io) { files.list }

    suspend fun downloaded(): Map<String, Long> = withContext(io) { files.all() }

    suspend fun remove(pair: String) = files.remove(pair)

    private companion object {
        const val TAG = "translate"
        const val KEPT = 300
        const val STEP = 256L * 1024
    }
}

@Module
@InstallIn(SingletonComponent::class)
object TranslateModule {
    @Provides @Singleton
    fun chatTranslator(
        @ApplicationContext context: Context,
        engine: TranslateEngine,
        http: dagger.Lazy<OkHttpClient>,
        @AppScope scope: CoroutineScope,
    ) = ChatTranslator(context.translateStore, engine, {
        val list = context.assets.open("translate/models.json").use { it.readBytes().decodeToString() }
        LanguageFiles(TranslateEngine.folder(context), http.get(), LanguageList.parse(list))
    }, scope)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TranslateEntryPoint {
    fun chatTranslator(): ChatTranslator
}

@Composable
fun rememberChatTranslator(): ChatTranslator {
    val context = LocalContext.current.applicationContext
    return remember(context) { EntryPointAccessors.fromApplication(context, TranslateEntryPoint::class.java).chatTranslator() }
}

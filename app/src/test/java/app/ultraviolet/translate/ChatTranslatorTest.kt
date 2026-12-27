package app.ultraviolet.translate

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.ultraviolet.twitch.chat.Fragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.Locale

/** The whole way of a message, with real downloads from a pretend server and a pretend engine. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatTranslatorTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val served = HashMap<String, Buffer>()
    private val main = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val locale = Locale.getDefault()

    private val engine = object : Translator {
        var broken = false
        override suspend fun detect(text: String) = if (text.startsWith("hola")) mapOf("es" to 0.9) else mapOf("en" to 0.9)
        override suspend fun translate(text: String, steps: List<LanguagePair>): String {
            if (broken) throw IOException("no engine")
            return steps.joinToString(" ", "$text via ") { it.key }
        }
    }

    @Before fun start() {
        Locale.setDefault(Locale.US)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                served[request.url.encodedPath]?.let { MockResponse.Builder().body(it.clone()).build() } ?: MockResponse(code = 404)
        }
        server.start()
    }

    @After fun stop() {
        scope.cancel()
        server.close()
        Locale.setDefault(locale)
    }

    private fun remote(path: String, text: String): LanguageList.Remote {
        val packed = Buffer().also { b -> GzipSink(b).buffer().use { it.writeUtf8(text) } }
        served["/$path"] = packed
        return LanguageList.Remote(path.substringAfter('/'), path, packed.clone().md5().hex(), packed.size)
    }

    private fun files() = LanguageFiles(
        folder.root.resolve("translate"), OkHttpClient(),
        LanguageList(server.url("/").toString().removeSuffix("/"), listOf("es-en", "en-de").associateWith { listOf(remote("$it/model", "model $it"), remote("$it/vocab", "vocab $it")) }),
    )

    private val files by lazy { files() }
    private val translator by lazy {
        ChatTranslator(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("t.preferences_pb") }, engine, { files }, scope, main, main)
    }

    /** Downloads run on real threads: lets both them and the test's clock go on until [done]. */
    private fun until(done: () -> Boolean) {
        repeat(500) {
            main.scheduler.advanceUntilIdle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("still ${translator.of("a")}")
    }

    private fun ask(id: String, text: String, from: String? = null) = translator.translate(message(Fragment.Text(text), id = id), null, from)

    @Test fun `asks before the download, then translates all that waited`() {
        ask("a", "hola uno"); ask("b", "hola dos")
        assertEquals(Translation.Working, translator.of("a"))
        until { translator.of("b") is Translation.Needs }
        assertEquals(Translation.Needs("es", files.list.size("es-en")), translator.of("a"))
        assertEquals(0, server.requestCount)
        translator.download("a")
        assertEquals(Translation.Downloading("es"), translator.of("a"))
        until { translator.of("a") is Translation.Done && translator.of("b") is Translation.Done }
        assertEquals(Translation.Done("es", "hola dos via es-en"), translator.of("b"))
        assertEquals("model es-en", folder.root.resolve("translate/${files.installed("es-en")!!.folder}/model").readText())
        assertEquals(setOf("es-en"), files.all().keys)
        // The next one needs no question.
        ask("c", "hola tres")
        until { translator.of("c") is Translation.Done }
        translator.hide("c")
        assertNull(translator.of("c"))
    }

    @Test fun `through English takes both downloads`() {
        runBlocking { files.download("es-en") {} }
        Locale.setDefault(Locale.GERMANY)
        ask("a", "hola")
        until { translator.of("a") is Translation.Needs }
        assertEquals(files.list.size("en-de"), (translator.of("a") as Translation.Needs).bytes)
        translator.download("a")
        until { translator.of("a") is Translation.Done }
        assertEquals(Translation.Done("es", "hola via es-en en-de"), translator.of("a"))
    }

    @Test fun `a damaged download leaves nothing behind and can be tried again`() {
        files // serves them
        val good = served.getValue("/es-en/vocab")
        served["/es-en/vocab"] = Buffer().also { b -> GzipSink(b).buffer().use { it.writeUtf8("something else") } }
        ask("a", "hola")
        until { translator.of("a") is Translation.Needs }
        translator.download("a")
        until { translator.of("a") is Translation.Failed }
        assertEquals(Translation.Failed(download = true), translator.of("a"))
        assertTrue(folder.root.resolve("translate").listFiles().orEmpty().isEmpty())
        served["/es-en/vocab"] = good
        ask("a", "hola")
        until { translator.of("a") is Translation.Needs }
        translator.download("a")
        until { translator.of("a") is Translation.Done }
    }

    @Test fun `the user's own language, one they name, and an engine that fails`() {
        runBlocking { files.download("es-en") {} }
        ask("a", "hello there")
        until { translator.of("a") is Translation.Same }
        ask("a", "hello there", from = "es")
        until { translator.of("a") is Translation.Done }
        engine.broken = true
        ask("a", "hola")
        until { translator.of("a") is Translation.Failed }
        assertEquals(Translation.Failed(download = false), translator.of("a"))
    }

    @Test fun `removing a language frees its room`() = runBlocking(Dispatchers.IO) {
        files.download("es-en") {}
        files.remove("es-en")
        assertNull(files.installed("es-en"))
        assertEquals(emptyMap<String, Long>(), files.all())
    }
}

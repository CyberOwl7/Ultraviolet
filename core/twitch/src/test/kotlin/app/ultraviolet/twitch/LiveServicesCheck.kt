package app.ultraviolet.twitch

import app.ultraviolet.twitch.emotes.SevenTvEventApi
import app.ultraviolet.twitch.emotes.StvSubscription
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.live.LiveStateGql
import app.ultraviolet.twitch.live.LiveTopics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Talks to the real Hermes, 7TV EventAPI and GraphQL endpoints with the app's own clients. Skipped unless the
 * environment variable `UV_LIVE_CHECK` holds comma-separated Twitch channel IDs of live channels, e.g.
 * `UV_LIVE_CHECK=90075649,207813352 ./gradlew :core:twitch:test --tests '*LiveServicesCheck'`.
 */
class LiveServicesCheck {
    private val channels = System.getenv("UV_LIVE_CHECK")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    @Test fun `the real services accept what the app sends`() = runBlocking {
        assumeTrue("set UV_LIVE_CHECK to run", channels.isNotEmpty())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val http = OkHttpClient()
        val log = { line: String -> println("[check] $line") }
        try {
            val hermes = HermesClient(http, scope, log = log)
            val topics = channels.flatMap(LiveTopics::channel)
            val answers = topics.map { t -> scope.async { withTimeout(30_000) { hermes.topic(t).first { it !is HermesEvent.Message } } } }
            val own = scope.async { withTimeout(30_000) { hermes.topic(LiveTopics.userPoints(channels.first()), auth = true).first() } }
            val results = answers.awaitAll()
            results.forEach { println("[check] $it") }
            results.forEach { assertEquals(HermesEvent.Subscribed::class, it::class) }
            assertEquals(HermesEvent.Refused(LiveTopics.userPoints(channels.first()), "NO_LOGIN"), own.await())

            val gql = LiveStateGql(http)
            channels.forEach { println("[check] snapshot $it: ${gql.snapshot(it)}") }

            val stv = SevenTvEventApi(http, scope, log = log)
            val first = withTimeout(120_000) { stv.subscribe(channels.flatMap(StvSubscription::channel)).first() }
            println("[check] 7TV: ${first::class.simpleName}")
        } finally {
            scope.cancel()
        }
    }
}

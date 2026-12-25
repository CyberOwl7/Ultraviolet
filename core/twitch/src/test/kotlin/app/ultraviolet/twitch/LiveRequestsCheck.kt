package app.ultraviolet.twitch

import app.ultraviolet.twitch.check.AccountChange
import app.ultraviolet.twitch.check.IntegrityProbe
import app.ultraviolet.twitch.check.Trouble
import app.ultraviolet.twitch.check.readOnly
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.gql.GqlShouts
import app.ultraviolet.twitch.gql.GqlTagStreams
import app.ultraviolet.twitch.gql.GqlWhispers
import app.ultraviolet.twitch.gql.TvGqlRouting
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.publicapi.TwitchPublic
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Asks gql.twitch.tv, signed out, whether it still knows every request of the app (also what the Twitch check does with
 * the user's login). Skipped unless the environment variable `UV_LIVE_CHECK` is set (see [LiveServicesCheck]):
 * `UV_LIVE_CHECK=90075649 ./gradlew :core:twitch:test --tests '*LiveRequestsCheck'`.
 */
class LiveRequestsCheck {
    private val channel = System.getenv("UV_LIVE_CHECK")?.substringBefore(',')?.trim().orEmpty()

    /** The app's classes only ask with a login: they get a made-up one, which is left out of what is sent. */
    private val signedOut = OkHttpClient.Builder().addNetworkInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().removeHeader("Authorization").build())
    }.build()

    @Test fun `Twitch still knows every change the app can make`() = runBlocking {
        assumeTrue("set UV_LIVE_CHECK to run", channel.isNotEmpty())
        val results = AccountChange.entries.associateWith { it.rehearse(signedOut, "nobody") }
        results.forEach { println("[check] $it") }
        assertEquals(emptyMap<AccountChange, Trouble?>(), results.filterValues { it != null })
    }

    @Test fun `Twitch still knows every question the app asks with a login`() = runBlocking {
        assumeTrue("set UV_LIVE_CHECK to run", channel.isNotEmpty())
        val http = signedOut.readOnly()
        val token = { "nobody" }
        val viewer = ViewerGql(http, token)
        val login = TwitchPublic(http).channels(ids = listOf(channel)).first().user.login
        val failed = linkedMapOf<String, String>()
        suspend fun ask(name: String, block: suspend () -> Any?) {
            val answer = runCatching { block() }
            println("[check] $name: ${answer.fold({ it.toString().take(300) }, { "FAILED $it" })}")
            answer.onFailure { failed[name] = it.toString() }
        }
        ask("points") { viewer.channelPoints(login)?.let { it.rewards.size to it.balance } }
        ask("streak") { viewer.watchStreak(channel) }
        ask("taking part") { viewer.viewerPart(channel) }
        ask("bits") { viewer.bitsBalance() }
        ask("identity") { viewer.chatIdentity(login) }
        ask("colour") { viewer.chatColor() }
        ask("emote variants") { viewer.emoteVariants(login)?.size }
        ask("profile") { viewer.channelProfile(login)?.followers }
        ask("suggestions") { viewer.channelSuggestions(login).size }
        ask("follow age") { viewer.followedAt(channel, channel) }
        ask("last live") { viewer.lastLive(channel) }
        ask("drops") { DropsGql(http, token).inventory() }
        ask("drop session") { DropsGql(http, token).currentSession(channel) }
        ask("shouts") { GqlShouts(http, token).run { listOf(access(), received(), sent(), groups(), reactions("0", channel)) } }
        ask("whispers") { GqlWhispers(http, token).run { listOf(threads(), messages("1", "2")) } }
        ask("benefits") { ViewerBenefitsGql(http, token).benefits(login) }
        ask("tags") { GqlTagStreams(http).streams("English").streams.size }
        ask("integrity, website") { IntegrityProbe(http).ask(PlaybackResolver.WEB_PLAYER_CLIENT_ID, "nobody") }
        ask("integrity, TV") { IntegrityProbe(http).ask(TvGqlRouting.ANDROID_TV_CLIENT_ID, "nobody") }
        assertEquals(emptyMap<String, String>(), failed)
    }
}

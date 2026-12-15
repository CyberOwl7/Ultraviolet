package app.ultraviolet.playback

import app.ultraviolet.chat.BadgeCategory
import app.ultraviolet.chat.BadgeKinds
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.emotes.mergePersonal
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.auth.TokenProvider
import app.ultraviolet.twitch.gql.AdFreeDecision
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.SubscriptionCheck
import app.ultraviolet.twitch.helix.UserSubscription
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.ui.login.ScopeFeatures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The official subscription check combined with the website's read, its gating, and the 7TV badge group. */
class ChatCosmeticsAppTest {
    /** Answers gql.twitch.tv with [web] (after [hold] is released, if given) and Helix from [helix] by path. */
    private class Fake(
        private val web: String,
        private val hold: CountDownLatch? = null,
        private val helix: Map<String, Pair<Int, String>> = emptyMap(),
    ) : Interceptor {
        val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun intercept(chain: Interceptor.Chain): Response {
            val r = chain.request()
            asked += r.url.encodedPath
            val (code, body) = if (r.url.host == "gql.twitch.tv") {
                hold?.await(3, TimeUnit.SECONDS)
                200 to web
            } else {
                helix[r.url.encodedPath] ?: (404 to """{"message":"no"}""")
            }
            return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody()).build()
        }
    }

    private val webNotSubscribedTurbo = """{"data":{"currentUser":{"id":"5","hasTurbo":true},"user":{"id":"9","self":{"subscriptionBenefit":null}}}}"""
    private val webSubscribedPrime =
        """{"data":{"currentUser":{"id":"5","hasTurbo":false},"user":{"id":"9","self":{"subscriptionBenefit":{"id":"x","tier":"1000","purchasedWithPrime":true}}}}}"""

    private fun gql(fake: Fake) = ViewerBenefitsGql(OkHttpClient.Builder().addInterceptor(fake).build(), { "t".repeat(30) })

    @Test fun `official subscribed wins and doesn't wait for the website`() = runTest {
        val hold = CountDownLatch(1)
        val benefits = AdFreeBenefits(gql(Fake(webNotSubscribedTurbo, hold)), official = {
            SubscriptionCheck.Subscribed(UserSubscription(tier = "2000", isGift = true))
        })
        val b = benefits.lookup("Chan")!!
        hold.countDown()
        assertEquals(true, b.subscribed)
        assertEquals("2000", b.tier)
        assertEquals(true, b.gift)
        assertTrue(b.official)
        assertNull(b.turbo) // the website hadn't answered yet
        assertEquals(mapOf("chan" to "2000"), benefits.tiers.value)
        assertEquals(AdFreeReason.Subscriber, AdFreeDecision.decide(null, true, b))
    }

    @Test fun `official not subscribed beats the website, Turbo still read there`() = runTest {
        val benefits = AdFreeBenefits(gql(Fake(webSubscribedPrime.replace("\"hasTurbo\":false", "\"hasTurbo\":true"))), official = { SubscriptionCheck.NotSubscribed })
        val b = benefits.lookup("chan")!!
        assertEquals(false, b.subscribed)
        assertEquals(true, b.turbo)
        assertTrue(b.official)
        assertEquals(AdFreeReason.Turbo, AdFreeDecision.decide(null, true, b))
        assertTrue(benefits.tiers.value.isEmpty())
    }

    @Test fun `without an official answer the website decides`() = runTest {
        for (official in listOf<OfficialSubscriptions?>(null, OfficialSubscriptions { null }, OfficialSubscriptions { SubscriptionCheck.Unknown(403) }, OfficialSubscriptions { error("offline") })) {
            val benefits = AdFreeBenefits(gql(Fake(webSubscribedPrime)), official = official)
            val b = benefits.lookup("chan")!!
            assertEquals(true, b.subscribed)
            assertFalse(b.official)
            assertEquals(mapOf("chan" to AdFreeBenefits.PRIME), benefits.tiers.value)
            benefits.clear()
            assertTrue(benefits.tiers.value.isEmpty())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `answers are forgotten when the app login changes`() = runTest {
        val fake = Fake(webSubscribedPrime)
        var official: SubscriptionCheck? = SubscriptionCheck.Subscribed(UserSubscription(tier = "3000"))
        val benefits = AdFreeBenefits(gql(fake), official = { official })
        val account = MutableStateFlow<Any?>("5" to true)
        val follow = launch(UnconfinedTestDispatcher(testScheduler)) { benefits.followAccount(account) }
        assertEquals("3000", benefits.lookup("chan")!!.tier)
        official = SubscriptionCheck.NotSubscribed
        assertEquals("3000", benefits.lookup("chan")!!.tier) // cached for the same account
        account.value = "6" to true // another account logged in
        assertEquals(false, benefits.lookup("chan")!!.subscribed)
        assertTrue(benefits.tiers.value.isEmpty())
        official = SubscriptionCheck.Subscribed(UserSubscription(tier = "2000"))
        account.value = null // logged out
        assertEquals("2000", benefits.lookup("chan")!!.tier)
        account.value = null // no change: kept
        official = SubscriptionCheck.NotSubscribed
        assertEquals("2000", benefits.lookup("chan")!!.tier)
        follow.cancel()
    }

    @Test fun `helix is asked only for the same account with the scope`() = runTest {
        val fake = Fake(
            "",
            helix = mapOf(
                "/helix/users" to (200 to """{"data":[{"id":"77","login":"chan","display_name":"Chan"}]}"""),
                "/helix/subscriptions/user" to (200 to """{"data":[{"broadcaster_id":"77","tier":"3000","is_gift":false}]}"""),
            ),
        )
        val tokens = object : TokenProvider {
            override suspend fun accessToken() = "token"
            override suspend fun refreshAfterRejection(rejected: String): String? = null
        }
        val helix = HelixClient(OkHttpClient.Builder().addInterceptor(fake).build(), "client", tokens, "https://api.twitch.tv/helix")
        var viewer: HelixViewer? = HelixViewer("5", "me", grantedSubscriptions = false)
        var web: String? = "me"
        val lookups = SubscriptionLookups({ helix }, { viewer }, { web })
        assertNull(lookups.check("chan")) // no scope yet
        viewer = HelixViewer("5", "me", grantedSubscriptions = true)
        web = "someone_else"
        assertNull(lookups.check("chan")) // the playback login is another account
        web = null
        assertNull(lookups.check("chan"))
        assertTrue(fake.asked.isEmpty())
        web = "Me"
        assertEquals("3000", (lookups.check("Chan") as SubscriptionCheck.Subscribed).subscription.tier)
        assertEquals("3000", (lookups.check("chan") as SubscriptionCheck.Subscribed).subscription.tier)
        assertEquals(1, fake.asked.count { it == "/helix/users" }) // the channel ID is looked up once
        assertTrue(SubscriptionLookups.granted(emptyList()))
        assertFalse(SubscriptionLookups.granted(listOf(Scopes.SUBSCRIPTIONS)))
    }

    @Test fun `7TV badges are a badge group and the new scope explains itself`() {
        assertEquals(BadgeCategory.SevenTv, BadgeKinds.categoryOf(BadgeKinds.SEVEN_TV_SET))
        assertTrue(BadgeKinds.visible("7tv", ChatDisplayPrefs()))
        assertFalse(BadgeKinds.visible("7tv", ChatDisplayPrefs(hiddenBadgeCategories = setOf(BadgeCategory.SevenTv))))
        assertFalse(BadgeKinds.visible("7tv", ChatDisplayPrefs(hiddenBadgeSets = setOf("7tv"))))
        assertTrue(ChatDisplayPrefs().stvPaints)
        assertNotNull(ScopeFeatures.of(Scopes.SUBSCRIPTIONS))
        assertNull(ScopeFeatures.of("user:read:follows"))
    }

    @Test fun `7TV and BTTV personal emotes of one user merge`() {
        fun index(provider: EmoteProvider, vararg names: String) =
            EmoteIndex(listOf(EmoteSet(provider, channel = true, emotes = names.map { Emote(it, "$provider-$it", provider, animated = false, zeroWidth = false, width = 28, height = 28, urls = listOf("https://x/$it")) })))
        val stv = index(EmoteProvider.SevenTv, "A", "Both")
        val bttv = index(EmoteProvider.Bttv, "B", "Both")
        assertNull(mergePersonal(null, null))
        assertEquals(bttv, mergePersonal(null, bttv))
        val merged = mergePersonal(stv, bttv)!!
        assertEquals(EmoteProvider.Bttv, merged["B"]?.provider)
        assertEquals(EmoteProvider.SevenTv, merged["Both"]?.provider) // EmoteIndex's provider order
    }
}

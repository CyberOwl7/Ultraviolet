package app.ultraviolet.twitch

import app.ultraviolet.twitch.emotes.GifLinks
import app.ultraviolet.twitch.gql.AdFreeDecision
import app.ultraviolet.twitch.gql.EmoteCard
import app.ultraviolet.twitch.gql.EmoteCardGql
import app.ultraviolet.twitch.gql.ViewerBenefits
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import app.ultraviolet.twitch.playback.AccessTokenInfo
import app.ultraviolet.twitch.playback.AdFreeReason
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Ad-free detection from the website's subscription answer, Twitch's emote card, Tenor GIFs (branch web-session). */
class WebSessionTest {
    private val server = MockWebServer()

    @Before fun setUp() = server.start()

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    // ---- Subscription / Turbo -----------------------------------------------------------------------------------

    @Test
    fun `anonymous answer knows nothing`() {
        // gql.twitch.tv's answer to the exact query without a login, 2026-11-26.
        val b = ViewerBenefitsGql.parse("""{"data":{"currentUser":null,"user":{"id":"71092938","self":null}},"extensions":{"durationMilliseconds":4,"operationName":"ViewerBenefits"}}""")
        assertTrue(b.unknown)
    }

    @Test
    fun `logged in answers`() {
        val subscribed = ViewerBenefitsGql.parse(
            """{"data":{"currentUser":{"id":"1","hasTurbo":false},"user":{"id":"2","self":{"subscriptionBenefit":{"id":"b","tier":"2000","purchasedWithPrime":false,"gift":{"isGift":true}}}}}}""",
        )
        assertEquals(ViewerBenefits(subscribed = true, tier = "2000", prime = false, gift = true, turbo = false), subscribed)
        val notSubscribed = ViewerBenefitsGql.parse("""{"data":{"currentUser":{"id":"1","hasTurbo":true},"user":{"id":"2","self":{"subscriptionBenefit":null}}}}""")
        assertEquals(false, notSubscribed.subscribed)
        assertEquals(true, notSubscribed.turbo)
        // The channel's part refused: subscription unknown, Turbo still read.
        val partly = ViewerBenefitsGql.parse(
            """{"errors":[{"message":"service error","path":["user","self"]}],"data":{"currentUser":{"id":"1","hasTurbo":false},"user":{"id":"2","self":null}}}""",
        )
        assertNull(partly.subscribed)
        assertEquals(false, partly.turbo)
        assertTrue(ViewerBenefitsGql.parse("not json").unknown)
        assertTrue(ViewerBenefitsGql.parse("""{"errors":[{"message":"PersistedQueryNotFound"}]}""").unknown)
    }

    @Test
    fun `query goes out with the web login and nothing without one`() = runTest {
        var token: String? = "webtoken123"
        val gql = ViewerBenefitsGql(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient")
        respond("""{"data":{"currentUser":{"id":"1","hasTurbo":false},"user":{"id":"2","self":{"subscriptionBenefit":null}}}}""")
        assertEquals(false, gql.benefits("SomeChannel")!!.subscribed)
        val request = server.takeRequest()
        assertEquals("OAuth webtoken123", request.headers["Authorization"])
        assertEquals("webclient", request.headers["Client-ID"])
        val body = request.body!!.utf8()
        assertTrue(body, body.contains("subscriptionBenefit") && body.contains("hasTurbo") && body.contains("\"login\":\"somechannel\""))
        token = null
        assertNull(gql.benefits("x"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `token decides, the website answer fills gaps`() {
        val silent = AccessTokenInfo(showAds = true)
        val explicitNo = AccessTokenInfo(subscriber = false, turbo = false, showAds = true, hideAds = false)
        val sub = ViewerBenefits(subscribed = true, turbo = false)
        val turbo = ViewerBenefits(subscribed = false, turbo = true)
        val none = ViewerBenefits(subscribed = false, turbo = false)
        // Token says ad-free: that's it.
        assertEquals(AdFreeReason.Subscriber, AdFreeDecision.decide(AccessTokenInfo(subscriber = true), true, none))
        // Token silent: the website answer decides.
        assertEquals(AdFreeReason.Subscriber, AdFreeDecision.decide(silent, true, sub))
        assertEquals(AdFreeReason.Turbo, AdFreeDecision.decide(silent, true, turbo))
        assertNull(AdFreeDecision.decide(silent, true, none))
        assertNull(AdFreeDecision.decide(silent, true, null))
        // Token explicitly not ad-free: the subscription answer still wins (Twitch's tokens say "not subscribed" for
        // subscribers too, and serve them no ads).
        assertEquals(AdFreeReason.Subscriber, AdFreeDecision.decide(explicitNo, true, sub))
        assertEquals(AdFreeReason.Turbo, AdFreeDecision.decide(explicitNo, true, turbo))
        assertNull(AdFreeDecision.decide(explicitNo, true, none))
        assertEquals(true, AdFreeDecision.tokenDisagrees(explicitNo, true, sub))
        assertEquals(false, AdFreeDecision.tokenDisagrees(silent, true, sub))
        assertEquals(false, AdFreeDecision.tokenDisagrees(explicitNo, true, none))
        // Anonymous token: never ad-free.
        assertNull(AdFreeDecision.decide(silent, false, sub))
        assertEquals(true, AdFreeDecision.confirms(AdFreeReason.Subscriber, sub))
        assertEquals(false, AdFreeDecision.confirms(AdFreeReason.Turbo, sub))
        assertNull(AdFreeDecision.confirms(AdFreeReason.NoAds, sub))
    }

    // ---- Emote card ---------------------------------------------------------------------------------------------

    @Test
    fun `emote card of a subscriber emote`() {
        // Live answer, 2026-11-26.
        val card = EmoteCardGql.parse(
            """{"data":{"emote":{"id":"305535174","token":"xqcOmega","type":"SUBSCRIPTIONS","assetType":"STATIC","subscriptionTier":"TIER_1","bitsBadgeTierSummary":null,"owner":{"id":"71092938","login":"xqc","displayName":"xQc","profileImageURL":"https://static-cdn.jtvnw.net/jtv_user_pictures/xqc-profile_image-9298dca608632101-70x70.jpeg"}}},"extensions":{"durationMilliseconds":29}}""",
        )
        assertEquals(
            EmoteCard(
                "305535174", "xqcOmega", "subscriptions", "1000", false,
                EmoteCard.Owner("71092938", "xqc", "xQc", "https://static-cdn.jtvnw.net/jtv_user_pictures/xqc-profile_image-9298dca608632101-70x70.jpeg"),
            ),
            card,
        )
    }

    @Test
    fun `global emote has no owner, unknown emote is null`() {
        val kappa = EmoteCardGql.parse(
            """{"data":{"emote":{"id":"25","token":"Kappa","type":"GLOBALS","assetType":"STATIC","subscriptionTier":null,"bitsBadgeTierSummary":null,"owner":null}},"extensions":{"valueCompletion":[{"message":"Cannot return null for non-nullable field User.login.","path":["emote","owner","login"],"extensions":{"code":"INVALID_GRAPHQL"}}]}}""",
        )!!
        assertEquals("globals", kappa.type)
        assertEquals("", kappa.tier)
        assertNull(kappa.owner)
        assertNull(EmoteCardGql.parse("""{"data":{"emote":null}}"""))
        assertEquals("bitstier", EmoteCardGql.helixType("BITS_BADGE_TIERS"))
        assertEquals("follower", EmoteCardGql.helixType("FOLLOWER"))
        assertEquals("hypetrain", EmoteCardGql.helixType("HYPE_TRAIN"))
        assertEquals("3000", EmoteCardGql.helixTier("TIER_3"))
        assertEquals("", EmoteCardGql.helixTier("PRIME"))
    }

    @Test
    fun `emote card request is anonymous`() = runTest {
        respond("""{"data":{"emote":{"id":"emotesv2_x","token":"xqcSlam","type":"SUBSCRIPTIONS","assetType":"ANIMATED","subscriptionTier":"TIER_2","owner":{"id":"7","login":"xqc","displayName":"xQc","profileImageURL":""}}}}""")
        val card = EmoteCardGql(OkHttpClient(), server.url("/gql").toString(), "webclient").card("emotesv2_x")!!
        assertEquals(true, card.animated)
        assertEquals("2000", card.tier)
        val request = server.takeRequest()
        assertNull(request.headers["Authorization"])
        assertTrue(request.body!!.utf8().contains("\"emoteID\":\"emotesv2_x\""))
    }

    // ---- Tenor --------------------------------------------------------------------------------------------------

    /** The meta tags of https://tenor.com/view/funny-cat-gif-16562092923826854229 as served on 2026-11-26. */
    private val tenorHead = """
        <!DOCTYPE html><html lang="en" dir="ltr"><head><script id="data" type="text/x-cache">eyJ...</script>
        <meta class="dynamic" name="twitter:image" content="https://media1.tenor.com/m/5dhfw7W12VUAAAAC/funny-cat.gif">
        <meta class="dynamic" name="twitter:player:stream" content="https://media.tenor.com/5dhfw7W12VUAAAPo/funny-cat.mp4">
        <meta class="dynamic" property="og:url" content="https://media1.tenor.com/m/5dhfw7W12VUAAAAC/funny-cat.gif">
        <meta class="dynamic" property="og:type" content="video.other">
        <meta class="dynamic" property="og:image" content="https://media1.tenor.com/m/5dhfw7W12VUAAAAC/funny-cat.gif">
        <meta class="dynamic" property="og:image:type" content="image/gif">
        <meta class="dynamic" property="og:video" content="https://media.tenor.com/5dhfw7W12VUAAAPo/funny-cat.mp4">
        </head><body><meta property="og:image" content="https://media1.tenor.com/m/later/other.gif"></body></html>
    """.trimIndent()

    @Test
    fun `tenor page gives its gif`() {
        assertEquals("https://media1.tenor.com/m/5dhfw7W12VUAAAAC/funny-cat.gif", GifLinks.tenorGifFromHtml(tenorHead))
        // Not a GIF, not Tenor's, not https: nothing.
        assertNull(GifLinks.tenorGifFromHtml("""<head><meta property="og:image" content="https://media.tenor.com/x/a.png"></head>"""))
        assertNull(GifLinks.tenorGifFromHtml("""<head><meta property="og:image" content="https://evil.example/a.gif"></head>"""))
        assertNull(GifLinks.tenorGifFromHtml("""<head><meta property="og:image" content="http://media.tenor.com/a.gif"></head>"""))
        // Attribute order and the fallback to twitter:image.
        assertEquals(
            "https://c.tenor.com/b.gif",
            GifLinks.tenorGifFromHtml("""<head><meta content="https://c.tenor.com/b.gif" name="twitter:image"></head>"""),
        )
    }

    @Test
    fun `tenor page is fetched only for tenor links`() = runTest {
        respond(tenorHead)
        val http = OkHttpClient()
        val gif = GifLinks.tenorGif(http, "https://tenor.com/view/funny-cat-gif-16562092923826854229", fetchUrl = server.url("/view"))
        assertEquals("https://media1.tenor.com/m/5dhfw7W12VUAAAAC/funny-cat.gif", gif)
        assertNull(GifLinks.tenorGif(http, "https://example.com/view/x", fetchUrl = server.url("/view")))
        assertEquals(1, server.requestCount)
        respond("gone", code = 404)
        assertNull(GifLinks.tenorGif(http, "https://tenor.com/view/x", fetchUrl = server.url("/view")))
        assertFalse(GifLinks.parse("https://tenor.com/view/funny-cat-gif-1")!!.image != null)
    }
}

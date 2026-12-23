package app.ultraviolet.emotes

import app.ultraviolet.channels.LiveSeen
import app.ultraviolet.channels.SeenChannel
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmoteOverhaulAppTest {
    private val hour = 60 * 60_000L
    private val day = 24 * hour

    @Test
    fun `channels to pre-load - live in the last 7 days, unchecked for a day, oldest check first`() {
        val now = 100 * day
        val list = listOf(
            SeenChannel("fresh", lastLive = now - hour, checkedAt = now - 2 * hour), // checked recently
            SeenChannel("old", lastLive = now - 8 * day, checkedAt = 0), // not live for 8 days
            SeenChannel("never", lastLive = now - 2 * day, checkedAt = 0),
            SeenChannel("yesterday", lastLive = now - hour, checkedAt = now - 30 * hour),
            SeenChannel("neverToo", lastLive = now - hour, checkedAt = 0),
        )
        assertEquals(listOf("neverToo", "never", "yesterday"), LiveSeen.due(list, now, limit = 5).map { it.id })
        assertEquals(listOf("neverToo"), LiveSeen.due(list, now, limit = 1).map { it.id })
    }

    @Test
    fun `seeing a channel live updates it and drops long-gone ones`() {
        val now = 100 * day
        val before = listOf(SeenChannel("a", "a", lastLive = now - 3 * day, checkedAt = 5), SeenChannel("gone", "gone", lastLive = now - 200 * day), SeenChannel("old", "old", lastLive = now - 30 * day))
        val after = LiveSeen.merge(before, listOf(SeenChannel("a", "a_new", lastLive = now), SeenChannel("b", "b", lastLive = now)), now)
        assertEquals(listOf("a", "b", "old"), after.map { it.id }) // kept for months: the offline list sorts by it
        assertEquals(SeenChannel("a", "a_new", lastLive = now, checkedAt = 5), after[0]) // keeps when it was checked
    }

    private fun emote(name: String, provider: EmoteProvider = EmoteProvider.SevenTv, animated: Boolean = false) =
        Emote(name, "id-$name", provider, animated, false, 28, 28, listOf("u1/$name", "u2/$name", "u3/$name"), gifUrls = if (animated) listOf("g1", "g2", "g3") else emptyList())

    @Test
    fun `autocomplete prefers what the user sends most`() {
        val pool = listOf(emote("KEKW"), emote("KEKWait"), emote("kekHeim"))
        assertEquals(listOf("KEKWait", "KEKW", "kekHeim"), suggestEmotes("KEK", pool, habits = EmoteHabits(EmoteUsage(counts = mapOf("SevenTv:id-KEKWait" to 4)))).map { it.name })
    }

    @Test
    fun `chat image URLs match what chat loads`() {
        val staticTwitch = emote("Kappa", EmoteProvider.Twitch)
        val animatedTwitch = emote("catJAM", EmoteProvider.Twitch, animated = true)
        assertEquals("https://static-cdn.jtvnw.net/emoticons/v2/id-Kappa/static/dark/2.0", EmotePrefetcher.chatUrl(staticTwitch, 2, dark = true))
        assertEquals(Fragment.Emote("catJAM", "id-catJAM", animated = true).url(false, "3.0"), EmotePrefetcher.chatUrl(animatedTwitch, 3, dark = false))
        assertEquals(EmotePrefetcher.chatUrl(staticTwitch, 1, true), EmotePrefetcher.chatUrl(Fragment.Emote("Kappa", "id-Kappa", false), 1, true))
        assertNull(EmotePrefetcher.chatUrl(Fragment.Text("hi"), 1, true))
    }

    @Test
    fun `emote pages on each service`() {
        assertEquals("https://7tv.app/emotes/id-x", EmoteDetails.pageUrl(emote("x")))
        assertEquals("https://betterttv.com/emotes/id-x", EmoteDetails.pageUrl(emote("x", EmoteProvider.Bttv)))
        assertEquals("https://www.frankerfacez.com/emoticon/id-x", EmoteDetails.pageUrl(emote("x", EmoteProvider.Ffz)))
        assertNull(EmoteDetails.pageUrl(emote("x", EmoteProvider.Twitch)))
    }

    @Test
    fun `a tapped Twitch emote becomes an emote with Twitch's URLs`() {
        val e = EmoteTaps.emoteOf(Fragment.Emote("Kappa", "25", animated = false))!!
        assertEquals(EmoteProvider.Twitch, e.provider)
        assertEquals("https://static-cdn.jtvnw.net/emoticons/v2/25/static/dark/3.0", e.url(3))
        assertNull(EmoteTaps.emoteOf(Fragment.Text("Kappa")))
    }
}

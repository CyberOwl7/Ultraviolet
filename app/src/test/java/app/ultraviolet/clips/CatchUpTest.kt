package app.ultraviolet.clips

import app.ultraviolet.twitch.helix.Clip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatchUpTest {
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60_000L
    private val day = 24 * hour

    private fun known(id: String, lastWatched: Long?, lastLive: Long = 0, seconds: Long = 0) = CatchUp.Known(id, "l$id", "N$id", "", lastWatched, lastLive, seconds)

    private fun clip(id: String, views: Int, at: Int? = null, video: String = "v1", created: String = "2026-12-24T10:00:00Z", length: Double = 30.0) =
        Clip(id = id, viewCount = views, vodOffset = at, videoId = if (at == null) "" else video, createdAt = created, duration = length)

    @Test fun `each channel from when it was last watched, a week when unknown, two at most`() {
        val since = CatchUp.channels(listOf(known("a", now - 2 * day), known("b", null), known("c", now - 60 * day)), now, 0).associate { it.id to it.since }
        assertEquals(mapOf("a" to now - 2 * day, "b" to now - 7 * day, "c" to now - 14 * day), since)
        val watched = CatchUp.channels(listOf(known("a", now - 2 * day), known("b", null)), now, 0).associate { it.id to it.watched }
        assertEquals(mapOf("a" to true, "b" to false), watched)
    }

    @Test fun `a channel watched just now has nothing to catch up on`() {
        assertEquals(emptyList<CatchUpChannel>(), CatchUp.channels(listOf(known("a", now - hour / 2)), now, 0))
    }

    @Test fun `caught up counts for every channel, until it is long ago`() {
        assertEquals(emptyList<CatchUpChannel>(), CatchUp.channels(listOf(known("a", now - 2 * day), known("b", null)), now, now))
        assertEquals(listOf(now - 3 * hour), CatchUp.channels(listOf(known("a", now - 2 * day)), now, now - 3 * hour).map { it.since })
    }

    @Test fun `channels seen live since come first, then the most watched`() {
        val order = CatchUp.channels(
            listOf(
                known("quiet", now - 2 * day, lastLive = now - 3 * day, seconds = 9_000),
                known("live", now - 2 * day, lastLive = now - day, seconds = 10),
                known("favorite", now - 2 * day, lastLive = now - day, seconds = 5_000),
                known("never", null, seconds = 0),
            ),
            now, 0,
        )
        assertEquals(listOf("favorite", "live", "quiet", "never"), order.map { it.id })
    }

    @Test fun `the most viewed clips, each moment once`() {
        val clips = listOf(clip("low", 5, 5_000), clip("best", 900, 1_000), clip("again", 300, 1_020), clip("later", 200, 1_100), clip("other", 100, 1_005, video = "v2"))
        assertEquals(listOf("best", "later", "other"), CatchUp.pick(clips, now - day, now, emptySet()).map { it.id })
        // Longer away: more of them.
        assertEquals(listOf("best", "later", "other", "low"), CatchUp.pick(clips, now - 5 * day, now, emptySet()).map { it.id })
    }

    @Test fun `a clip seen before doesn't come back, nor does another of its moment`() {
        val clips = listOf(clip("best", 900, 1_000), clip("again", 300, 1_020), clip("later", 200, 2_000))
        assertEquals(listOf("later"), CatchUp.pick(clips, now - day, now, setOf("best")).map { it.id })
    }

    @Test fun `without a past broadcast, clips made within a minute are one moment`() {
        val a = clip("a", 1)
        assertTrue(CatchUp.sameMoment(a, clip("b", 1, created = "2026-12-24T10:00:40Z")))
        assertFalse(CatchUp.sameMoment(a, clip("c", 1, created = "2026-12-24T10:02:00Z")))
        assertFalse(CatchUp.sameMoment(clip("d", 1, created = ""), clip("e", 1, created = "")))
        assertTrue(CatchUp.sameMoment(a, a))
    }

    @Test fun `the last visit is kept per channel, the newest first`() {
        val list = CatchUpStore.withWatched(listOf(LastWatched("a", 1), LastWatched("b", 2)), listOf("B", "c"), 9)
        assertEquals(listOf("b" to 9L, "c" to 9L, "a" to 1L), list.map { it.login to it.at })
    }
}

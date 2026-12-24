package app.ultraviolet.playback

import app.ultraviolet.twitch.FakeBroadcast
import app.ultraviolet.twitch.FakeBroadcast.Break
import app.ultraviolet.twitch.FakeBroadcast.Companion.SEGMENT_MS
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** The ad blocker on a pretend broadcast with ad breaks, its playlists read one after the other as a player does. */
class AdBlockerTest {
    @Volatile private var now = 0L
    private val broadcast = FakeBroadcast()
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, FakeBroadcast.Session>()
    private var recorded = false
    private val twitch = FakeTwitchCopies({ if (recorded) broadcast.recording(now) else null }) { sessions[it]?.playlist(now) }
    private val blocker = AdBlocker(
        BackupStreams(PlaybackResolver(twitch.http), twitch.http),
        RecordingStreams(twitch.http, VideoPlaybackResolver(twitch.http)),
        twitch.http,
    )
    private val restarts: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())
    private val collector = CoroutineScope(Dispatchers.Unconfined).apply { launch { blocker.restarts.collect { restarts += it } } }
    private val given = SegmentLog()

    @After fun tearDown() {
        collector.cancel()
        blocker.close()
    }

    private fun open(vararg breaks: Break, block: Boolean = true) {
        sessions["main"] = broadcast.Session("main", breaks.toList())
        blocker.setPolicy("someone", block, useBackup = true)
        blocker.setAdFree("someone", null)
        blocker.process(FakeTwitchCopies.MAIN_MASTER, FakeTwitchCopies.master("main"))
    }

    /** Reads the main stream's playlist every 2 s of the broadcast (in less real time) until [until]; what the break said each time. */
    private fun play(until: Long, lowLatency: Boolean = true): List<AdBreak?> = buildList {
        while (now < until) {
            now += SEGMENT_MS
            given.read(blocker.process(FakeTwitchCopies.mediaUrl("main"), sessions["main"]!!.playlist(now), lowLatency))
            add(blocker.adBreak.value)
            // More than the least time between two looks at the copy's playlist.
            Thread.sleep(AdBlocker.INLINE_MIN_GAP_MS + 20)
        }
    }

    @Test fun `a break plays on from the ad-free copy without a repeat or a gap`() {
        for (type in listOf("embed", "popout", "site", "autoplay")) sessions[type] = broadcast.Session(type, datedOff = 900, firstNumber = 7_000)
        open(Break(firstLive = 30, adsMs = listOf(15_000), resumeEarly = false))
        now = 28 * SEGMENT_MS
        val breaks = play(until = 48 * SEGMENT_MS)

        val moments = given.moments
        assertEquals((moments.first()!!..moments.last()!!).toList(), moments)
        assertEquals((given.numbers.first()..given.numbers.last()).toList(), given.numbers)
        assertTrue(given.uris.any { "/embed/" in it || "/popout/" in it || "/site/" in it })
        val shown = breaks.filterNotNull()
        assertTrue(shown.isNotEmpty())
        assertTrue(shown.all { it.mode == AdBreakMode.Replaced && it.atLiveEdge })
        // Twitch keeps the ads at the front of the playlist for another half a minute: the break is over all the same.
        assertTrue("Amazon" in sessions["main"]!!.playlist(now))
        assertNull(blocker.adBreak.value)
        // Nothing of the ads is downloaded, so nothing tells Twitch that they were watched.
        assertFalse(twitch.requests.any { it.startsWith("file") })
    }

    @Test fun `without an ad-free copy the ads are cut and the stream goes on after them`() {
        val brk = Break(firstLive = 30, adsMs = listOf(14_000), resumeEarly = false)
        for (type in listOf("embed", "popout", "site", "autoplay")) sessions[type] = broadcast.Session(type, listOf(Break(0, listOf(1_000_000), false)))
        open(brk)
        now = 28 * SEGMENT_MS
        val breaks = play(until = 44 * SEGMENT_MS)
        assertEquals(setOf(AdBreakMode.Paused), breaks.mapNotNull { it?.mode }.toSet())
        assertNull(blocker.adBreak.value)
        assertFalse(null in given.moments)
        assertTrue(given.moments.containsAll(listOf(29L, brk.resumesAt)))
        // The player has fallen out of the playlist then and starts over; asked to only if it stays stuck.
        assertEquals(listOf(false), restarts)
    }

    @Test fun `without an ad-free copy the stream's own recording plays through the ads`() {
        recorded = true
        for (type in listOf("embed", "popout", "site", "autoplay")) sessions[type] = broadcast.Session(type, listOf(Break(0, listOf(1_000_000), false)))
        open(Break(firstLive = 30, adsMs = listOf(14_000), resumeEarly = false))
        now = 28 * SEGMENT_MS
        val breaks = play(until = 44 * SEGMENT_MS)
        val shown = breaks.filterNotNull()
        assertTrue("$shown", shown.any { it.recording && it.backupQuality == "720p" })
        // Its distance to live is what it is: not one to be caught up on, nor one that says "as live as before".
        assertTrue(shown.all { it.mode == AdBreakMode.Replaced && it.recording != it.atLiveEdge })
        assertNull(blocker.adBreak.value)
        val pieces = given.uris.filter { "/recorded/" in it }.map { it.substringAfterLast('/').substringBefore('.').toInt() }
        assertTrue("$pieces", pieces.isNotEmpty() && pieces == (pieces.first()..pieces.last()).toList())
        assertFalse(given.uris.any { "/ad-" in it })
    }

    @Test fun `with ads allowed the playlist is left alone and the break shows as playing`() {
        open(Break(firstLive = 30, adsMs = listOf(14_000), resumeEarly = false), block = false)
        now = 32 * SEGMENT_MS
        val text = sessions["main"]!!.playlist(now)
        assertEquals(text, blocker.process(FakeTwitchCopies.mediaUrl("main"), text))
        assertEquals(AdBreakMode.Playing, blocker.adBreak.value?.mode)
        now = 42 * SEGMENT_MS
        blocker.process(FakeTwitchCopies.mediaUrl("main"), sessions["main"]!!.playlist(now))
        assertNull(blocker.adBreak.value)
    }

    @Test fun `allowing ads after a break goes on where the player is, and starts over when the next ads come`() {
        for (type in listOf("embed", "popout", "site", "autoplay")) sessions[type] = broadcast.Session(type)
        open(Break(30, listOf(15_000), resumeEarly = false, heldMs = 8_000), Break(60, listOf(14_000), resumeEarly = false))
        now = 28 * SEGMENT_MS
        play(until = 46 * SEGMENT_MS)
        blocker.setPolicy("someone", block = false, useBackup = true)
        assertEquals(emptyList<Boolean>(), restarts)
        play(until = 58 * SEGMENT_MS)
        val moments = given.moments
        assertEquals((moments.first()!!..moments.last()!!).toList(), moments)
        val before = blocker.numbering
        now = 62 * SEGMENT_MS
        val text = sessions["main"]!!.playlist(now)
        assertEquals(text, blocker.process(FakeTwitchCopies.mediaUrl("main"), text))
        assertEquals(listOf(true), restarts)
        assertTrue(blocker.numbering != before)
    }

    @Test fun `loading a stream again keeps its session`() {
        open()
        assertNull(PrimedPlaylists.take(FakeTwitchCopies.MAIN_MASTER))
        assertTrue(blocker.keepSession(FakeTwitchCopies.MAIN_MASTER))
        assertEquals(FakeTwitchCopies.master("main"), PrimedPlaylists.take(FakeTwitchCopies.MAIN_MASTER))
        assertFalse(blocker.keepSession("https://usher.ttvnw.net/api/channel/hls/other.m3u8?sig=x"))
        blocker.reset()
        assertFalse(blocker.keepSession(FakeTwitchCopies.MAIN_MASTER))
    }

    @Test fun `ads the stream starts with are waited out on the copy from the first playlist on`() {
        for (type in listOf("embed", "popout", "site", "autoplay")) sessions[type] = broadcast.Session(type)
        open(Break(firstLive = 20, adsMs = listOf(30_000), resumeEarly = false))
        // Opened in the middle of the ads: Twitch lists nothing else.
        now = 32 * SEGMENT_MS
        sessions["main"] = broadcast.Session("main", listOf(Break(firstLive = 0, adsMs = listOf(100 * SEGMENT_MS), resumeEarly = false)))
        given.read(blocker.process(FakeTwitchCopies.mediaUrl("main"), sessions["main"]!!.playlist(now), lowLatency = true))
        assertTrue("${given.uris}", given.moments.size >= 5 && null !in given.moments)
        assertNotNull(blocker.adBreak.value)
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
    }
}

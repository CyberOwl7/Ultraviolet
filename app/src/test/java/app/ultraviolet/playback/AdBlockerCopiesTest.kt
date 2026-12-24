package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * The ad blocker while the player switches between whole copies of a stream: during a seamless switch both
 * copies' playlists arrive, and which copy a playlist belongs to goes by its URL.
 */
class AdBlockerCopiesTest {
    /** The player types whose copy has ads. */
    private val withAds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val twitch = FakeTwitchCopies { media(it, ads = it in withAds) }
    private val blocker = AdBlocker(BackupStreams(PlaybackResolver(twitch.http), twitch.http), RecordingStreams(twitch.http, VideoPlaybackResolver(twitch.http)), twitch.http)
    private val switches: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val collector = CoroutineScope(Dispatchers.Unconfined).apply { launch { blocker.switches.collect { switches += it } } }

    @After fun tearDown() {
        collector.cancel()
        blocker.reset()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private fun segments(text: String) = text.lines().filter { it.startsWith("https://") }

    @Test fun `while copies change, each playlist is handled as the copy it belongs to`() {
        // The main stream keeps its ads throughout (so the background watch doesn't switch back meanwhile).
        withAds += "main"
        blocker.setPolicy("someone", block = true, useBackup = true)
        blocker.process(FakeTwitchCopies.MAIN_MASTER, FakeTwitchCopies.master("main"))
        val mainMedia = FakeTwitchCopies.mediaUrl("main")

        // Ads without times can't be filled in place: once a backup is found, the whole stream switches to it.
        waitFor("the switch to a backup copy") {
            blocker.process(mainMedia, ADS_WITHOUT_TIMES)
            switches.isNotEmpty()
        }
        val firstCopy = switches.single()
        val first = firstCopy.toHttpUrl().queryParameter("sig")!!
        assertTrue(first != "main")
        // The player gets the master playlist the copy was found with, not another session's.
        assertEquals(FakeTwitchCopies.master(first), PrimedPlaylists.take(firstCopy))

        // The new player loads the backup copy; the old one still loads the main stream, which is only filtered
        // (its ads cut) and starts no other switch.
        assertEquals(FakeTwitchCopies.master(first), blocker.process(firstCopy, FakeTwitchCopies.master(first)))
        val backupOut = blocker.process(FakeTwitchCopies.mediaUrl(first), media(first, ads = false))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
        assertEquals(2, segments(backupOut).size)
        val mainOut = blocker.process(mainMedia, ADS_WITHOUT_TIMES)
        assertEquals(listOf("https://cdn.example/main/s1.ts"), segments(mainOut))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
        assertEquals(1, switches.size)

        // The backup copy gets ads itself: they're cut, and another player's copy is switched to.
        withAds += first
        val withAds = blocker.process(FakeTwitchCopies.mediaUrl(first), media(first, ads = true))
        assertFalse(withAds.contains("ad.ts"))
        assertEquals(AdBreakMode.Paused, blocker.adBreak.value?.mode)
        waitFor("the switch to another copy") { switches.size == 2 }
        val secondCopy = switches[1]
        assertTrue(secondCopy.toHttpUrl().queryParameter("sig") != first)

        // Now the other copy speaks for the break, the first one (still loading until the hand-over) doesn't.
        blocker.process(secondCopy, FakeTwitchCopies.master(secondCopy.toHttpUrl().queryParameter("sig")!!))
        val type = secondCopy.toHttpUrl().queryParameter("sig")!!
        blocker.process(FakeTwitchCopies.mediaUrl(type), media(type, ads = false))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
        blocker.process(FakeTwitchCopies.mediaUrl(first), media(first, ads = true))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
    }

    private companion object {
        fun media(copy: String, ads: Boolean) = buildString {
            append("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:100\n")
            append("#EXT-X-PROGRAM-DATE-TIME:2026-11-26T10:00:00.000Z\n#EXTINF:2.000,live\nhttps://cdn.example/$copy/s1.ts\n")
            append("#EXT-X-PROGRAM-DATE-TIME:2026-11-26T10:00:02.000Z\n")
            append(if (ads) "#EXTINF:2.000,Amazon|1\nhttps://cdn.example/$copy/ad.ts\n" else "#EXTINF:2.000,live\nhttps://cdn.example/$copy/s2.ts\n")
        }

        /** The main stream's break, without program date-times: nothing to fill it in place by. */
        const val ADS_WITHOUT_TIMES = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:1\n" +
            "#EXTINF:2.000,live\nhttps://cdn.example/main/s1.ts\n#EXTINF:2.000,Amazon|1\nhttps://cdn.example/main/ad.ts\n"
    }
}

package app.ultraviolet.twitch

import app.ultraviolet.twitch.FakeBroadcast.Break
import app.ultraviolet.twitch.FakeBroadcast.Companion.SEGMENT_MS
import app.ultraviolet.twitch.FakeBroadcast.Companion.liveNumber
import app.ultraviolet.twitch.FakeBroadcast.Companion.seconds
import app.ultraviolet.twitch.playback.AdFilter
import app.ultraviolet.twitch.playback.AdSplicer
import app.ultraviolet.twitch.playback.CopyWindow
import app.ultraviolet.twitch.playback.LowLatencyPlaylist
import app.ultraviolet.twitch.playback.PlaylistTail
import app.ultraviolet.twitch.playback.Splice
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AdSplicerTest {
    private val broadcast = FakeBroadcast()

    /**
     * A player as Media3 behaves: it asks for the segments by number, one after the other, and starts over near the
     * end when the next one is no longer listed. Checks on the way that a number (and its time) keeps its meaning.
     */
    private class FakePlayer(private val strict: Boolean = true) {
        private data class Listed(val uri: String, val timeMs: Long?)

        private val known = HashMap<Long, Listed>()
        private val tail = PlaylistTail()
        private var next: Long? = null
        private var timeMs: Long? = null
        val played = mutableListOf<String>()
        /** Live segment → when (ms) the player first knew of it. */
        val heardOf = HashMap<Long, Long>()
        var startedOver = 0
        /** The longest it was given nothing new (Media3 stops with an error after 7 s), and since when it is now. */
        var longestUnchanged = 0L
        private var changedAt = 0L
        /** When it was told of each piece of the stream, and how long that is. */
        private val got = mutableListOf<Pair<Long, Long>>()
        private var end = 0L
        val live: List<Long?> get() = played.map(::liveNumber)

        /** With the stream itself playing out at [from], each piece of the recording was there before the one before it ended. */
        fun recordingInTime(from: Long): Boolean {
            var end = from
            return got.filter { it.second == FakeBroadcast.RECORDED_MS }.all { (at, length) -> (at <= end).also { end += length } }
        }

        fun load(playlist: String, now: Long) {
            val text = tail.hold("u", LowLatencyPlaylist.addPrefetchSegments(playlist))
            var number = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(text)!!.groupValues[1].toLong()
            val first = number
            var time: Long? = null
            var length = 0L
            var empty = false
            // Media3 reads the first time and adds up lengths from there.
            for (line in text.lines()) when {
                line.startsWith("#EXT-X-PROGRAM-DATE-TIME:") -> if (time == null) time = Instant.parse(line.substringAfter(':')).toEpochMilli()
                line.startsWith("#EXTINF:") -> length = (line.substringAfter(':').substringBefore(',').toDouble() * 1000).toLong()
                line == "#EXT-X-GAP" -> empty = true
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val listed = Listed(if (empty) EMPTY else line, time)
                    empty = false
                    val before = known.put(number, listed)
                    if (strict && before != null && next.let { it != null && number < it }) {
                        assertEquals("segment $number changed at $now", liveNumber(before.uri), liveNumber(listed.uri))
                        if (before.timeMs != null && time != null) assertEquals("time of segment $number changed at $now", before.timeMs.toDouble(), time.toDouble(), 2.0)
                    }
                    number++
                    time = time?.plus(length)
                }
            }
            if (number + first > end) {
                end = number + first
                changedAt = now
            }
            if (changedAt > 0) longestUnchanged = maxOf(longestUnchanged, now - changedAt)
            if (number == first) return
            if (next == null) next = maxOf(first, number - 3)
            if (next!! < first) {
                startedOver++
                next = maxOf(first, number - 3)
                timeMs = null
            }
            while (next!! < number) {
                val s = known.getValue(next!!)
                if (s.uri != EMPTY) {
                    played += s.uri
                    got += now to (if ("/720p30/" in s.uri) FakeBroadcast.RECORDED_MS else SEGMENT_MS)
                }
                liveNumber(s.uri)?.let { heardOf.putIfAbsent(it, now) }
                next = next!! + 1
            }
        }
    }

    private fun window(session: FakeBroadcast.Session, now: Long): CopyWindow =
        AdFilter.liveWindow(session.playlist(now), "https://cdn.example/${session.name}.m3u8")

    /** Plays [main] from [from] to [until] (ms), with [copy] as the ad-free copy at each moment. */
    private fun play(
        main: FakeBroadcast.Session,
        from: Long,
        until: Long,
        player: FakePlayer = FakePlayer(),
        random: Random = Random(1),
        lowLatency: Boolean = true,
        copy: (now: Long) -> CopyWindow?,
    ): Pair<FakePlayer, List<Pair<Long, Splice>>> {
        val splicer = AdSplicer()
        val splices = mutableListOf<Pair<Long, Splice>>()
        var now = from
        var before = ""
        while (now < until) {
            val text = main.playlist(now)
            val splice = splicer.splice(URL, text, copy(now), lowLatency, now)
            splices += now to splice
            player.load(splice.playlist, now)
            // Media3's reload times: the target duration, half of it when nothing was new.
            now += (if (text == before) 1_000 else 2_000) + random.nextLong(0, 150)
            before = text
        }
        return player to splices
    }

    private fun assertInOrder(live: List<Long?>) {
        assertFalse("an ad was played: $live", live.contains(null))
        live.zipWithNext { a, b -> assertEquals("after $a in $live", a!! + 1, b) }
    }

    @Test fun `a stream without ads is handed on untouched`() {
        val splicer = AdSplicer()
        val text = broadcast.Session("main").playlist(100_000)
        assertSame(text, splicer.splice(URL, text, lowLatency = true).playlist)
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://x/720p.m3u8\n"
        assertSame(master, splicer.splice(URL, master).playlist)
    }

    @Test fun `a break plays on from the copy without a repeat, a gap or an ad`() {
        for (seed in 1..60) {
            val random = Random(seed)
            fun ads() = List(random.nextInt(1, 5)) { listOf(15_015L, 30_030L, 20_034L, 30_231L, 14_500L).random(random) + random.nextLong(0, 1_900) }
            val first = random.nextLong(30, 60)
            val second = first + 150 + random.nextLong(0, 40)
            val breaks = listOf(first, second).map {
                Break(it, ads(), random.nextBoolean(), heldMs = random.nextLong(5_000, 38_000), numbersSkipped = random.nextInt(0, 3) * 6)
            }
            val main = broadcast.Session("main", breaks, datedOff = random.nextLong(-900, 900), firstNumber = random.nextLong(0, 5_000), fmp4 = seed % 3 == 0)
            val copy = broadcast.Session("copy", datedOff = random.nextLong(-900, 900), firstNumber = 77, fmp4 = seed % 3 == 0)
            val lag = random.nextLong(0, 600)
            val (player, splices) = play(main, 40_000, 700_000, random = random) { now -> window(copy, now - lag) }
            assertInOrder(player.live)
            assertEquals("seed $seed", 0, player.startedOver)
            // Told of each segment while it is still being made, through the breaks as well as outside them.
            val late = player.heardOf.filterKeys { it > 25 }.maxOf { (n, at) -> at - n * SEGMENT_MS }
            assertTrue("seed $seed: heard of a segment $late ms after its start", late <= 1_500)
            // Twitch's own playlist again after the held ads are gone.
            assertFalse(splices.last().second.onCopy)
            assertTrue(player.played.last().contains("/main/"))
        }
    }

    @Test fun `without live numbers the times line the copy up`() {
        for (seed in 1..40) {
            val random = Random(seed)
            val brk = Break(40, seconds(30.0, 15.5), resumeEarly = random.nextBoolean())
            val main = broadcast.Session("main", listOf(brk), withLiveNumbers = false)
            val copy = broadcast.Session("copy", datedOff = random.nextLong(-600, 600), withLiveNumbers = false)
            val (player, _) = play(main, 40_000, 260_000, FakePlayer(strict = false), random) { now -> window(copy, now - 300) }
            assertFalse(player.live.contains(null))
            // Twitch's own times move at a break's end by up to a segment: at most one repeated or missing there.
            assertTrue("${player.live}", player.live.zipWithNext().count { (a, b) -> a!! + 1 != b!! } <= 1)
            assertEquals(0, player.startedOver)
        }
    }

    @Test fun `without a copy the player waits and starts over once the stream is back`() {
        val brk = Break(40, seconds(30.0, 15.5), resumeEarly = false)
        val (player, splices) = play(broadcast.Session("main", listOf(brk)), 60_000, 240_000) { null }
        assertFalse(player.live.contains(null))
        assertEquals(1, player.startedOver)
        assertTrue(splices.first { it.first > 90_000 }.second.starved)
        // On air again within a few seconds of the ads' end, not once the ad block has left the playlist.
        assertTrue(player.heardOf.getValue(brk.resumesAt) - brk.resumesAt * SEGMENT_MS < 5_000)
        assertTrue("nothing new for ${player.longestUnchanged} ms", player.longestUnchanged < STUCK_MS)
        val after = player.live.drop(player.live.indexOf(39L) + 1)
        assertInOrder(after)
    }

    @Test fun `a copy found in the middle of the break takes over from there`() {
        val brk = Break(40, seconds(30.0, 30.0, 30.0), resumeEarly = false)
        val copy = broadcast.Session("copy", datedOff = 300)
        // Found soon: the copy still lists what came next. Late: the player starts over on the copy.
        val (soon, _) = play(broadcast.Session("main", listOf(brk)), 60_000, 300_000) { now -> window(copy, now).takeIf { now > 92_000 } }
        assertInOrder(soon.live)
        assertEquals(0, soon.startedOver)
        val (late, _) = play(broadcast.Session("main", listOf(brk)), 60_000, 300_000) { now -> window(copy, now).takeIf { now > 135_000 } }
        assertEquals(1, late.startedOver)
        assertInOrder(late.live.drop(late.live.indexOf(39L) + 1))
    }

    @Test fun `another copy goes on where one gets ads itself`() {
        val brk = Break(40, seconds(30.0, 30.0, 30.0), resumeEarly = true)
        val first = broadcast.Session("first", listOf(Break(55, seconds(60.0), resumeEarly = false)), datedOff = -700)
        val second = broadcast.Session("second", datedOff = 800)
        val (player, _) = play(broadcast.Session("main", listOf(brk)), 60_000, 300_000) { now ->
            window(if (now < 113_000) first else second, now)
        }
        assertInOrder(player.live)
        assertEquals(0, player.startedOver)
        assertTrue(player.played.any { "/first/" in it } && player.played.any { "/second/" in it })
    }

    @Test fun `a stream that starts with ads starts on the copy`() {
        val brk = Break(100, seconds(30.0, 15.5), resumeEarly = false)
        val main = broadcast.Session("main", listOf(brk))
        val copy = broadcast.Session("copy")
        val player = FakePlayer()
        // The first playlist has nothing but ads.
        val (_, splices) = play(main, 232_000, 330_000, player) { now -> window(copy, now) }
        assertTrue(splices.first().second.onCopy)
        assertInOrder(player.live)
        assertEquals(0, player.startedOver)
    }

    @Test fun `without a copy such a stream starts empty and then with its own`() {
        val main = broadcast.Session("main", listOf(Break(100, seconds(30.0, 15.5), resumeEarly = false)))
        val (player, splices) = play(main, 232_000, 330_000) { null }
        assertTrue(splices.first().second.starved)
        assertFalse(splices.first().second.playlist.contains("#EXTINF"))
        assertInOrder(player.live)
        assertTrue("nothing new for ${player.longestUnchanged} ms", player.longestUnchanged < STUCK_MS)
    }

    @Test fun `without a live copy the recording fills the break, and the stream starts over after it`() {
        for ((first, delay) in listOf(40L to 4_000L, 41L to 6_000L, 42L to 4_000L, 43L to 9_000L, 44L to 5_000L)) {
            val brk = Break(first, seconds(30.0, 30.0, 15.5), resumeEarly = false)
            val (player, splices) = play(broadcast.Session("main", listOf(brk)), 60_000, 260_000) { now ->
                AdFilter.liveWindow(broadcast.recording(now, delay), "https://vod.example/x/720p30/index-dvr.m3u8").let { it.copy(segments = it.segments.takeLast(6), recording = true) }
            }
            val recorded = player.played.filter { "/720p30/" in it }.map { it.substringAfterLast('/').removeSuffix(".ts").toLong() }
            recorded.zipWithNext { a, b -> assertEquals("$recorded", a + 1, b) }
            // From a little before where the stream left off (never past it) to past where it was back.
            val left = first * SEGMENT_MS
            assertTrue("left at $left: $recorded", left - recorded.first() * FakeBroadcast.RECORDED_MS in 5_000..30_000)
            assertTrue(recorded.size * FakeBroadcast.RECORDED_MS >= 60_000)
            // The player always has more to play than it takes for the next to come.
            val during = splices.filter { it.second.onRecording }
            assertTrue(during.none { it.second.starved })
            assertTrue(player.recordingInTime(from = left))
            // What its times are off by: from the moment it shows first to where the stream left off. Chat waits that long.
            val behind = left - recorded.first() * FakeBroadcast.RECORDED_MS
            assertEquals("$recorded", setOf(behind), during.map { it.second.recordingBehindMs }.toSet())
            assertEquals(1, player.startedOver)
            assertInOrder(player.live.filterIndexed { i, _ -> "/720p30/" !in player.played[i] }.let { it.drop(it.indexOf(first - 1) + 1) })
            assertTrue("nothing new for ${player.longestUnchanged} ms", player.longestUnchanged < 17_500)
        }
    }

    @Test fun `a stream that starts with ads starts on the recording when there is no live copy`() {
        val brk = Break(100, seconds(30.0, 15.5), resumeEarly = false)
        val (player, splices) = play(broadcast.Session("main", listOf(brk)), 232_000, 300_000) { now ->
            AdFilter.liveWindow(broadcast.recording(now), "https://vod.example/x/720p30/index-dvr.m3u8").copy(recording = true)
        }
        assertTrue(splices.first().second.onRecording)
        assertEquals("https://vod.example/x/720p30/20.ts", player.played.first())
        assertEquals(1, player.startedOver)
    }

    @Test fun `a player that loads the stream again after a break gets the same times`() {
        val brk = Break(40, seconds(30.7), resumeEarly = false, heldMs = 10_000)
        val main = broadcast.Session("main", listOf(brk))
        val copy = broadcast.Session("copy", datedOff = 900)
        val splicer = AdSplicer()
        for (now in 60_000L..150_000L step 2_000L) splicer.splice(URL, main.playlist(now), window(copy, now), lowLatency = true)
        fun times(text: String) = text.lines().filter { it.startsWith("#EXT-X-PROGRAM-DATE-TIME") }.zip(text.lines().filter { it.startsWith("https://") }.map(::liveNumber))
        val going = times(splicer.splice(URL, main.playlist(151_000)).playlist).associate { it.second to it.first }
        // The copy itself, played outright, and the main stream in another quality: all on the same clock.
        val outright = times(splicer.splice("copy", copy.playlist(151_000)).playlist)
        val other = times(splicer.splice("other", main.playlist(151_000)).playlist)
        assertTrue(outright.size > 5 && other.size > 5)
        for ((time, number) in outright + other) going[number]?.let { assertEquals("live $number", it, time) }
    }

    @Test fun `segments in another container aren't mixed in`() {
        val main = broadcast.Session("main", listOf(Break(40, seconds(30.0), resumeEarly = false)))
        val splicer = AdSplicer()
        splicer.splice(URL, main.playlist(78_000))
        val splice = splicer.splice(URL, main.playlist(88_000), window(broadcast.Session("copy", fmp4 = true), 88_000))
        assertTrue(splice.misaligned && splice.starved)
        assertFalse(splice.playlist.contains("/copy/"))
    }

    @Test fun `a stream without times or live numbers is only cut`() {
        val live = "#EXTINF:2.000,live\nhttps://cdn.example/main/live-1.ts\n"
        val start = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:5\n"
        val splicer = AdSplicer()
        val copy = window(broadcast.Session("copy"), 80_000)
        val cut = splicer.splice(URL, start + live + "#EXTINF:2.000,Amazon|1\nhttps://cdn.example/main/ad.ts\n", copy)
        assertTrue(cut.misaligned)
        assertEquals(listOf("https://cdn.example/main/live-1.ts"), cut.playlist.lines().filter { it.startsWith("https") })
        assertTrue(cut.playlist.contains("#EXT-X-MEDIA-SEQUENCE:5\n"))
        assertFalse(cut.playlist.contains("PROGRAM-DATE-TIME"))
        // Back again: Twitch's own numbers.
        val back = splicer.splice(URL, start + "#EXTINF:2.000,Amazon|1\nhttps://cdn.example/main/ad.ts\n" + live.replace("-1", "-9"), copy)
        assertTrue(back.playlist.contains("#EXT-X-MEDIA-SEQUENCE:6\n"))
        assertEquals(listOf("https://cdn.example/main/live-9.ts"), back.playlist.lines().filter { it.startsWith("https") })
    }

    private companion object {
        const val URL = "https://cdn.example/main.m3u8"
        /** A segment that says itself that nothing is in it. */
        const val EMPTY = ""
        /** Media3 gives up on a playlist that hasn't changed for longer: 3.5 times the longest segment. */
        const val STUCK_MS = 7_000L
    }
}

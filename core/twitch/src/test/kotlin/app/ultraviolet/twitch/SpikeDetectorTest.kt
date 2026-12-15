package app.ultraviolet.twitch

import app.ultraviolet.twitch.moderation.BotWave
import app.ultraviolet.twitch.moderation.SpikeDetector
import app.ultraviolet.twitch.moderation.SpikeLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpikeDetectorTest {
    private val day = 24 * 3600 * 1000L
    private val now = 1_000_000_000L

    /** A minute of calm chat: one message every 4 seconds from regulars, ending at [end]. */
    private fun SpikeDetector.calmMinute(end: Long) {
        for (t in end - 60_000 until end step 4_000) {
            val user = "regular${t % 5}"
            onMessage(t, user, "hello $t")
            markFirstTime(user, false)
        }
    }

    @Test
    fun `steady chat is calm`() {
        val d = SpikeDetector()
        d.calmMinute(now)
        val stats = d.stats(now)
        assertEquals(SpikeLevel.CALM, stats.level)
        assertEquals(0.25, stats.baselinePerSecond, 0.05)
    }

    @Test
    fun `a busy chat that was just opened is not a spike`() {
        val d = SpikeDetector()
        for (i in 0 until 50) d.onMessage(now - 9_000 + i * 180L, "u$i", "msg $i")
        assertEquals(SpikeLevel.CALM, d.stats(now).level)
    }

    @Test
    fun `a burst of first-time chatters is suspicious`() {
        val d = SpikeDetector()
        d.calmMinute(now)
        for (i in 0 until 40) {
            d.onMessage(now + i * 200L, "new$i", "hey streamer $i nice stream")
            d.markFirstTime("new$i", true)
        }
        val stats = d.stats(now + 8_000)
        assertEquals(SpikeLevel.SUSPICIOUS, stats.level)
        assertTrue(stats.messagesPerSecond >= 3.9)
        assertEquals(1.0, stats.firstTimeShare!!, 0.1)
    }

    @Test
    fun `a burst of regulars is just busy`() {
        val d = SpikeDetector()
        d.calmMinute(now)
        for (i in 0 until 40) {
            d.onMessage(now + i * 200L, "fan${i % 20}", "POG ${i * 7}")
            d.markFirstTime("fan${i % 20}", false)
            d.setAccountCreated("fan${i % 20}", now - 400 * day)
        }
        val stats = d.stats(now + 8_000)
        assertEquals(SpikeLevel.BUSY, stats.level)
        assertEquals(0.0, stats.newAccountShare!!, 0.0)
    }

    @Test
    fun `copy-pasted text from many accounts is suspicious even from old accounts`() {
        val d = SpikeDetector()
        d.calmMinute(now)
        for (i in 0 until 30) {
            d.onMessage(now + i * 250L, "bot$i", "Want more viewers? visit example dot com\u200B" + " ".repeat(i % 3))
            d.markFirstTime("bot$i", false)
        }
        val stats = d.stats(now + 8_000)
        assertTrue(stats.duplicateShare > 0.9)
        assertEquals(SpikeLevel.SUSPICIOUS, stats.level)
    }

    @Test
    fun `a raid explains first-time chatters, but not brand-new accounts`() {
        val raid = SpikeDetector()
        raid.calmMinute(now)
        raid.onRaid(now, "friendly_streamer")
        for (i in 0 until 40) {
            raid.onMessage(now + i * 200L, "raider$i", "raid hype ${i * 3}")
            raid.markFirstTime("raider$i", true)
            raid.setAccountCreated("raider$i", now - 300 * day)
        }
        val raidStats = raid.stats(now + 8_000)
        assertEquals(SpikeLevel.RAID, raidStats.level)
        assertEquals("friendly_streamer", raidStats.raidFrom)

        val hate = SpikeDetector()
        hate.calmMinute(now)
        hate.onRaid(now, "someone")
        for (i in 0 until 40) {
            hate.onMessage(now + i * 200L, "fresh$i", "words ${i * 3}")
            hate.setAccountCreated("fresh$i", now - day)
        }
        assertEquals(SpikeLevel.SUSPICIOUS, hate.stats(now + 8_000).level)
    }

    @Test
    fun `old data is forgotten and the raid wears off`() {
        val d = SpikeDetector()
        d.onRaid(now, "x")
        d.calmMinute(now)
        val later = d.stats(now + 10 * 60_000)
        assertEquals(0.0, later.messagesPerSecond, 0.0)
        assertNull(later.raidFrom)
    }

    @Test
    fun `bot wave matching ignores invisible characters, case, spacing and counters`() {
        assertEquals("follow me at site", BotWave.normalize("Follow  me at SITE!!! \u200B\uDB40\uDC00"))
        assertEquals(BotWave.normalize("join now 12"), BotWave.normalize("JOIN NOW #13"))
        assertEquals("🔥🔥", BotWave.normalize("🔥🔥 "))

        fun sample(id: String, user: String, text: String, at: Long, exempt: Boolean = false) =
            BotWave.Sample(id, user, user, user.uppercase(), text, at, exempt)
        val target = sample("t", "b1", "cheap viewers at example", now)
        val samples = listOf(
            sample("1", "b2", "Cheap viewers at example!", now - 30_000),
            sample("2", "b3", "cheap  viewers at example\u200B", now + 5_000),
            sample("3", "b2", "cheap viewers at example 2", now - 1_000),
            sample("4", "old", "cheap viewers at example", now - 61_000),
            sample("5", "mod", "cheap viewers at example", now - 1_000, exempt = true),
            sample("6", "fan", "nice stream", now - 1_000),
            target,
        )
        val matches = BotWave.find(samples, target, windowMillis = 60_000)
        assertEquals(listOf("b3", "b1", "b2"), matches.map { it.userId })
        assertEquals(2, matches.first { it.userId == "b2" }.count)
        assertEquals(1, matches.first { it.userId == "b1" }.count)
    }
}

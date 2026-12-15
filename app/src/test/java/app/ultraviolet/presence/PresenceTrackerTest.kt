package app.ultraviolet.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceTrackerTest {
    private val on = PresenceSettings(enabled = true)
    private fun inputs(
        settings: PresenceSettings = on,
        channel: String? = "streamer",
        playing: Boolean = true,
        lurking: Boolean = false,
        online: Boolean = true,
        metered: Boolean = false,
        webLogin: Boolean = true,
        shown: Boolean = true,
        otherWebPage: Boolean = false,
        shared: Boolean = false,
    ) = PresenceInputs(settings, webLogin, channel, playing, lurking, online, metered, shown, otherWebPage, shared)

    private fun reason(d: PresenceDecision) = (d as? PresenceDecision.Idle)?.reason

    @Test fun `off by default, and nothing without what it needs`() {
        val t = PresenceTracker()
        assertEquals(IdleReason.Off, reason(t.update(inputs(settings = PresenceSettings()), 0)))
        assertEquals(IdleReason.NoWindow, reason(t.update(inputs(shown = false), 0)))
        assertEquals(IdleReason.NoWebLogin, reason(t.update(inputs(webLogin = false), 0)))
        assertEquals(IdleReason.NothingPlaying, reason(t.update(inputs(channel = null), 0)))
        assertEquals(IdleReason.Paused, reason(t.update(inputs(playing = false), 0)))
        val run = t.update(inputs(), 0)
        assertEquals(PresenceDecision.Run("streamer", 1), run)
    }

    @Test fun `picked channels and lurk only`() {
        val t = PresenceTracker()
        val picked = on.copy(channels = PresenceChannels.Picked, picked = setOf("other"))
        assertEquals(IdleReason.NotThisChannel, reason(t.update(inputs(settings = picked), 0)))
        assertTrue(t.update(inputs(settings = picked, channel = "Other"), 0) is PresenceDecision.Run)
        val lurk = on.copy(whenToRun = PresenceWhen.Lurking)
        assertEquals(IdleReason.NotLurking, reason(t.update(inputs(settings = lurk), 0)))
        assertTrue(t.update(inputs(settings = lurk, lurking = true), 0) is PresenceDecision.Run)
    }

    @Test fun `the same run continues while nothing changes`() {
        val t = PresenceTracker()
        val first = t.update(inputs(), 0)
        assertEquals(first, t.update(inputs(), 5_000))
        assertEquals(first, t.update(inputs(metered = false), 10_000))
    }

    @Test fun `short pauses are bridged, long ones stop it, playing again resumes in a new web view`() {
        val t = PresenceTracker(pauseGraceMs = 30_000)
        val first = t.update(inputs(), 0)
        assertEquals(first, t.update(inputs(playing = false), 1_000))
        assertEquals(first, t.update(inputs(playing = false), 30_000))
        assertEquals(IdleReason.Paused, reason(t.update(inputs(playing = false), 31_000)))
        val again = t.update(inputs(), 40_000)
        assertTrue(again is PresenceDecision.Run)
        assertNotEquals(first, again)
    }

    @Test fun `the timer counts running time only and stops at the limit`() {
        val t = PresenceTracker()
        val s = on.copy(limitMinutes = 15)
        t.update(inputs(settings = s), 0)
        t.update(inputs(settings = s), 10 * 60_000L)
        assertEquals(10 * 60_000L, t.runMs)
        // Mobile data for an hour (Wi-Fi only): doesn't count.
        assertEquals(IdleReason.MobileData, reason(t.update(inputs(settings = s, metered = true), 11 * 60_000L)))
        t.update(inputs(settings = s, metered = true), 71 * 60_000L)
        assertEquals(11 * 60_000L, t.runMs)
        assertTrue(t.update(inputs(settings = s), 72 * 60_000L) is PresenceDecision.Run)
        assertEquals(IdleReason.TimeUp, reason(t.update(inputs(settings = s), 76 * 60_000L)))
        // Keep going: another 15 minutes.
        t.restart(s)
        assertTrue(t.update(inputs(settings = s), 77 * 60_000L) is PresenceDecision.Run)
        assertEquals(30 * 60_000L, t.limitMs(s))
        assertEquals(IdleReason.TimeUp, reason(t.update(inputs(settings = s), 92 * 60_000L)))
    }

    @Test fun `no limit means no limit`() {
        val t = PresenceTracker()
        val s = on.copy(limitMinutes = 0)
        t.update(inputs(settings = s), 0)
        assertTrue(t.update(inputs(settings = s), 10 * 3_600_000L) is PresenceDecision.Run)
        assertEquals(0L, t.limitMs(s))
    }

    @Test fun `a stop holds until the channel changes, and a new channel starts over`() {
        val t = PresenceTracker()
        t.update(inputs(), 0)
        t.update(inputs(), 60_000)
        t.stopByUser()
        assertEquals(IdleReason.StoppedByUser, reason(t.update(inputs(), 61_000)))
        assertEquals(IdleReason.StoppedByUser, reason(t.update(inputs(), 600_000)))
        val other = t.update(inputs(channel = "another"), 601_000)
        assertEquals("another", (other as PresenceDecision.Run).login)
        assertEquals(0L, t.runMs)
    }

    @Test fun `switching channels makes a new web view at once`() {
        val t = PresenceTracker()
        val a = t.update(inputs(channel = "a"), 0) as PresenceDecision.Run
        val b = t.update(inputs(channel = "b"), 1_000) as PresenceDecision.Run
        assertEquals("b", b.login)
        assertNotEquals(a.run, b.run)
    }

    @Test fun `network policy`() {
        val t = PresenceTracker()
        assertEquals(IdleReason.Offline, reason(t.update(inputs(online = false), 0)))
        assertEquals(IdleReason.MobileData, reason(t.update(inputs(metered = true), 0)))
        val any = on.copy(network = PresenceNetwork.Any)
        assertTrue(t.update(inputs(settings = any, metered = true), 0) is PresenceDecision.Run)
    }

    @Test fun `with a shared cookie store it waits for other twitch pages, plus a moment after`() {
        val t = PresenceTracker(handoverMs = 1_500)
        t.update(inputs(shared = true), 0)
        assertEquals(IdleReason.OtherWebPage, reason(t.update(inputs(otherWebPage = true, shared = true), 1_000)))
        assertEquals(IdleReason.OtherWebPage, reason(t.update(inputs(shared = true), 2_000)))
        assertTrue(t.update(inputs(shared = true), 3_600) is PresenceDecision.Run)
        // Own profile: no need to wait.
        val u = PresenceTracker()
        assertTrue(u.update(inputs(otherWebPage = true, shared = false), 0) is PresenceDecision.Run)
    }

    @Test fun `retry makes a new web view for the same channel`() {
        val t = PresenceTracker()
        val first = t.update(inputs(), 0) as PresenceDecision.Run
        val again = t.retry() as PresenceDecision.Run
        assertEquals(first.login, again.login)
        assertNotEquals(first.run, again.run)
        assertEquals(again, t.update(inputs(), 5_000))
    }

    @Test fun `page health from loading only`() {
        assertEquals(PageStatus.Loading, PageHealth.status(0, null, false, 10_000))
        assertEquals(PageStatus.NoVideo, PageHealth.status(0, null, false, PageHealth.NO_VIDEO_AFTER_MS))
        assertEquals(PageStatus.Playing, PageHealth.status(0, 50_000, false, 55_000))
        assertEquals(PageStatus.NoVideo, PageHealth.status(0, 50_000, false, 50_000 + PageHealth.STALE_AFTER_MS))
        assertEquals(PageStatus.Failed, PageHealth.status(0, 50_000, true, 51_000))
        assertTrue(PageHealth.isVideoHost("video-edge-abc.fra05.abs.hls.ttvnw.net"))
        assertTrue(PageHealth.isVideoHost("usher.ttvnw.net"))
        assertFalse(PageHealth.isVideoHost("gql.twitch.tv"))
        assertFalse(PageHealth.isVideoHost("ttvnw.net.example.com"))
        assertFalse(PageHealth.isVideoHost(null))
    }

    @Test fun `data estimates`() {
        assertEquals(90..225, PresenceBudget.perHour())
        assertEquals(23..56, PresenceBudget.forLimit(15))
        assertNull(PresenceBudget.forLimit(0))
        assertEquals(0, PresenceBudget.megabytes(0))
        assertEquals(158, PresenceBudget.megabytes(3_600_000L))
    }

    @Test fun `settings and page addresses`() {
        assertTrue(PresenceSettings().let { !it.enabled && it.network == PresenceNetwork.WifiOnly && it.limitMinutes == 60 })
        assertTrue(PresenceSettings(channels = PresenceChannels.Picked, picked = setOf("abc")).appliesTo("ABC"))
        assertEquals("https://www.twitch.tv/abc", PresencePage.url("abc", PresenceSite.Desktop))
        assertEquals("https://m.twitch.tv/abc", PresencePage.url("abc", PresenceSite.Mobile))
        // Presentation only: no network calls, no clicks in the script.
        val script = PresencePage.PRESENTATION_SCRIPT
        assertFalse(script.contains("fetch(") || script.contains("XMLHttpRequest") || script.contains(".click("))
        assertFalse(script.contains("cookie"))
        // The gate script clicks gate buttons only: no network calls, no reading or setting cookies.
        val gates = PresencePage.GATE_SCRIPT
        assertFalse(gates.contains("fetch(") || gates.contains("XMLHttpRequest") || gates.contains("document.cookie"))
        assertTrue(gates.contains("content-classification-gate-overlay-start-watching-button"))
        // Refusing cookies is tried before accepting them.
        assertTrue(gates.indexOf("consent-banner-reject") < gates.indexOf("consent-banner-accept"))
        // No accept while a refusing button that can be pressed shows; the watcher stops when idle, and logs with the prefix.
        assertTrue(gates.contains("(refused || offersRefusal()) && targets[i] === 'consent-banner-accept'"))
        assertTrue(gates.contains("!r.disabled && r.getClientRects().length > 0 && refuse.test(label(r))"))
        assertTrue(gates.contains("if (++idle >= 200) disarm();"))
        assertTrue(gates.contains("console.log('uv-gate:' + why)"))
        // Gates are Twitch's own banner and overlays, not anything whose class mentions "mature" or "consent".
        assertFalse(gates.contains("[class*=\"mature\"]") || gates.contains("[class*=\"consent\"]"))
    }
}

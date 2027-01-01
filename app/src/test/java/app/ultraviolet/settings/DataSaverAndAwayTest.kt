package app.ultraviolet.settings

import androidx.media3.common.TrackSelectionParameters
import app.ultraviolet.playback.StreamChoices
import app.ultraviolet.playback.withLimits
import app.ultraviolet.twitch.playback.QualityLimits
import app.ultraviolet.twitch.playback.VariantRestriction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverAndAwayTest {
    private val metered = true

    @Test fun `data saver does nothing on unmetered networks or after play anyway`() {
        val cut = DataSaverPrefs(action = MeteredAction.CutConnection)
        assertEquals(DataSaverDecision.NONE, DataSaverDecision.of(cut, metered = false, allowed = false))
        assertEquals(DataSaverDecision.NONE, DataSaverDecision.of(cut, metered, allowed = true))
        assertEquals(DataSaverDecision.NONE, DataSaverDecision.of(DataSaverPrefs(), metered, allowed = false))
    }

    @Test fun `the daily mobile limit applies once used up, on top of the action`() {
        val prefs = DataSaverPrefs(MeteredAction.LimitBandwidth, maxVideoKbps = 1_500, dailyCapMb = 500)
        assertEquals(1_500_000, DataSaverDecision.of(prefs, metered, false, mobileBytesToday = 499_000_000).maxVideoBitrate)
        val reached = DataSaverDecision.of(prefs, metered, false, mobileBytesToday = 500_000_000)
        assertEquals(DataSaverDecision.LOWEST_BITRATE, reached.maxVideoBitrate)
        assertTrue(reached.capReached)
        assertTrue(DataSaverDecision.of(prefs.copy(capAction = CapAction.AudioOnly), metered, false, 600_000_000).audioOnly)
        assertTrue(DataSaverDecision.of(prefs.copy(capAction = CapAction.StopStreams), metered, false, 600_000_000).stopStreams)
        assertEquals(DataSaverDecision.NONE, DataSaverDecision.of(prefs, metered = false, allowed = false, mobileBytesToday = 600_000_000))
        assertFalse(DataSaverDecision.of(prefs.copy(dailyCapMb = 0), metered, false, 9_000_000_000).capReached)
    }

    @Test fun `downloads keep off metered networks once the data saver is set up, or the day's limit used up`() {
        assertFalse(DataSaverDecision.holdsDownloads(DataSaverPrefs(MeteredAction.Off), 9_000_000_000))
        assertTrue(DataSaverDecision.holdsDownloads(DataSaverPrefs(MeteredAction.LimitBandwidth), 0))
        val cap = DataSaverPrefs(MeteredAction.Off, dailyCapMb = 500)
        assertFalse(DataSaverDecision.holdsDownloads(cap, 499_000_000))
        assertTrue(DataSaverDecision.holdsDownloads(cap, 500_000_000))
    }

    @Test fun `usage log adds per day and network and keeps the newest days`() {
        val d = java.time.LocalDate.of(2026, 12, 1)
        val log = UsageLog().add(d, 10, metered = true).add(d, 5, metered = false).add(d.plusDays(1), 7, metered = true).add(d, 0, true)
        assertEquals(UsageDay("2026-12-01", 10, 5), log.on(d))
        assertEquals(UsageDay("", 17, 5), log.since(d))
        assertEquals(UsageDay("", 7, 0), log.since(d.plusDays(1)))
        assertEquals(1, log.add(d.plusDays(2), 1, true, keep = 1).days.size)
    }

    @Test fun `each metered action asks for its own`() {
        val limit = DataSaverDecision.of(DataSaverPrefs(MeteredAction.LimitBandwidth, maxVideoKbps = 700), metered, false)
        assertEquals(700_000, limit.maxVideoBitrate)
        assertFalse(limit.stopStreams)
        val stop = DataSaverDecision.of(DataSaverPrefs(MeteredAction.StopStreams), metered, false)
        assertTrue(stop.stopStreams)
        assertFalse(stop.blockAll)
        val cut = DataSaverDecision.of(DataSaverPrefs(MeteredAction.CutConnection), metered, false)
        assertTrue(cut.stopStreams && cut.blockAll)
        assertNull(cut.maxVideoBitrate)
    }

    @Test fun `the bitrate cap reaches the track selection and beats always-highest`() {
        val base = TrackSelectionParameters.Builder().build()
        val capped = base.withLimits(QualityLimits(highest = true, maxBitrate = 1_500_000))
        assertEquals(1_500_000, capped.maxVideoBitrate)
        assertFalse(capped.forceHighestSupportedBitrate)
        assertEquals(Int.MAX_VALUE, base.withLimits(QualityLimits()).maxVideoBitrate)
        // Lurking: the lowest one, whatever else is asked for, and only while it lasts.
        val lurking = base.withLimits(QualityLimits(highest = true, lowest = true))
        assertTrue(lurking.forceLowestBitrate && !lurking.forceHighestSupportedBitrate)
        assertFalse(lurking.withLimits(QualityLimits(highest = true)).forceLowestBitrate)
        // The cap survives multi-view's height cap.
        assertEquals(1_000, QualityLimits(maxBitrate = 1_000).cappedAt(720).maxBitrate)
    }

    @Test fun `pip is offered while lurking only with sound or when asked`() {
        val prefs = PlayerUiPrefs()
        assertTrue(prefs.pipAllowed(lurking = false, lurkSound = false))
        assertFalse(prefs.pipAllowed(lurking = true, lurkSound = false))
        assertTrue(prefs.pipAllowed(lurking = true, lurkSound = true))
        assertTrue(prefs.copy(pipWhileLurking = true).pipAllowed(lurking = true, lurkSound = false))
    }

    @Test fun `out of sight it plays the lowest quality with sound unless set`() {
        assertEquals(AwayAction.LurkWithSound, PlayerUiPrefs().awayAction(screenOff = false))
        assertEquals(AwayAction.LurkWithSound, PlayerUiPrefs().awayAction(screenOff = true))
    }

    @Test fun `lurk with sound by the app itself keeps to the sound where only that is wanted`() {
        val away = StreamChoices(lurking = true, lurkSound = true, lurkAuto = true)
        assertEquals(VariantRestriction.LowestVideo, away.restriction())
        assertEquals(VariantRestriction.AudioOnly, away.restriction(soundOnly = true))
        assertEquals(VariantRestriction.AudioOnly, away.copy(audioOnly = true).restriction())
        // A lurk of the viewer's own, or a muted one, still counts as a viewer of the picture.
        assertEquals(VariantRestriction.LowestVideo, away.copy(lurkAuto = false, audioOnly = true).restriction())
        assertEquals(VariantRestriction.LowestVideo, away.copy(lurkSound = false).restriction(soundOnly = true))
        assertEquals(VariantRestriction.AudioOnly, StreamChoices().restriction(soundOnly = true))
        assertEquals(VariantRestriction.None, StreamChoices().restriction())
    }

    @Test fun `screen off follows leaving the app unless set`() {
        val prefs = PlayerUiPrefs(away = AwayAction.Lurk)
        assertEquals(AwayAction.Lurk, prefs.awayAction(screenOff = true))
        assertEquals(AwayAction.Pause, prefs.copy(screenOff = AwayAction.Pause).awayAction(screenOff = true))
        assertEquals(AwayAction.Lurk, prefs.copy(screenOff = AwayAction.Pause).awayAction(screenOff = false))
    }

    @Test fun `stored sizes stay in range`() {
        assertEquals(100, UiScales.clamp(null, 50..200))
        assertEquals(200, UiScales.clamp(900, 50..200))
    }
}

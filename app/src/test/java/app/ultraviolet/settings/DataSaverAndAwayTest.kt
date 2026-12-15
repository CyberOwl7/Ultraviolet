package app.ultraviolet.settings

import androidx.media3.common.TrackSelectionParameters
import app.ultraviolet.playback.withLimits
import app.ultraviolet.twitch.playback.QualityLimits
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

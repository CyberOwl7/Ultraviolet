package app.ultraviolet.twitch

import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.publicapi.WatchStreakInfo
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchStreakParseTest {
    private fun parse(json: String) = ViewerGql.parseWatchStreak(TwitchJson.parseToJsonElement(json).jsonObject)

    @Test
    fun aStreakCounts() {
        assertEquals(
            WatchStreakInfo(12, "ACTIVE"),
            parse("""{"channel":{"self":{"watchStreakMilestone":{"state":"ACTIVE","watchStreakMilestone":{"value":"12"}}}}}"""),
        )
    }

    @Test
    fun noStreakForTheViewerIsZero() {
        // Twitch knows the viewer (self) but has no streak: never started, or broken. The old number must go.
        assertEquals(WatchStreakInfo(0, null), parse("""{"channel":{"self":{"watchStreakMilestone":null}}}"""))
        assertEquals(WatchStreakInfo(0, null), parse("""{"channel":{"self":{}}}"""))
        assertEquals(0, parse("""{"channel":{"self":{"watchStreakMilestone":{"state":"BROKEN","watchStreakMilestone":null}}}}""")?.count)
        assertEquals(0, parse("""{"channel":{"self":{"watchStreakMilestone":{"watchStreakMilestone":{"value":"0"}}}}}""")?.count)
    }

    @Test
    fun nothingAboutTheViewerIsUnknown() {
        assertNull(parse("""{"channel":null}"""))
        assertNull(parse("""{"channel":{"self":null}}"""))
        assertNull(parse("""{"channel":{"self":{"watchStreakMilestone":{"watchStreakMilestone":{"value":"lots"}}}}}"""))
    }
}

class WatchStreakShareTest {
    @Test
    fun shareableOnlyWithAMilestoneTwitchOffers() {
        assertEquals(true, app.ultraviolet.twitch.publicapi.WatchStreakInfo(12, "ACTIVE", "m", "SHAREABLE").shareable)
        assertEquals(true, app.ultraviolet.twitch.publicapi.WatchStreakInfo(12, "ACTIVE", "m", "CAN_SHARE").shareable)
        assertEquals(false, app.ultraviolet.twitch.publicapi.WatchStreakInfo(12, "ACTIVE", "m", "SHARED").shareable)
        assertEquals(false, app.ultraviolet.twitch.publicapi.WatchStreakInfo(12, "ACTIVE", null, "SHAREABLE").shareable)
        assertEquals(false, app.ultraviolet.twitch.publicapi.WatchStreakInfo(0, null, "m", "SHAREABLE").shareable)
    }

    @Test
    fun aRejectedMessageFieldIsRecognised() {
        assertEquals(true, ViewerGql.rejectsMessage("Field \"message\" is not defined by type \"ShareViewerMilestoneInput\"."))
        assertEquals(true, ViewerGql.rejectsMessage("Field \"messageBody\" is not defined by type \"ShareViewerMilestoneInput\"."))
        assertEquals(false, ViewerGql.rejectsMessage("NOT_ALLOWED"))
    }
}

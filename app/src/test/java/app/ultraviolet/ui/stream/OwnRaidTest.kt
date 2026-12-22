package app.ultraviolet.ui.stream

import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.live.RaidEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class OwnRaidTest {
    private fun raid(id: String = "r1", source: String = "42") =
        Raid(id, source, "7", "target", "Target", "", 10, createdAtMillis = 1_000, forceAfterSeconds = 90)

    private val pending = OwnRaid.Pending(RaidTarget("7", "target", "Target"))

    @Test fun `a raid shows from its first message until it goes`() {
        val own = OwnRaid("42")
        assertEquals(pending, own.next(RaidEvent.Update(raid())))
        assertEquals(OwnRaid.Over, own.next(RaidEvent.Go(raid())))
        // The countdown's last message can come after the go; the next raid shows again.
        assertEquals(OwnRaid.Unchanged, own.next(RaidEvent.Update(raid())))
        assertEquals(pending, own.next(RaidEvent.Update(raid("r2"))))
        // Twitch repeats the go: the new raid's countdown goes on.
        assertEquals(OwnRaid.Unchanged, own.next(RaidEvent.Go(raid())))
        assertEquals(OwnRaid.Over, own.next(RaidEvent.Cancelled(raid("r2"))))
    }

    @Test fun `a raid called off here stays away`() {
        val own = OwnRaid("42")
        own.next(RaidEvent.Update(raid()))
        own.ended()
        assertEquals(OwnRaid.Unchanged, own.next(RaidEvent.Update(raid())))
        assertEquals(pending, own.next(RaidEvent.Update(raid("r2"))))
    }

    @Test fun `raids out of other channels are not ours`() {
        val own = OwnRaid("42")
        assertEquals(OwnRaid.Unchanged, own.next(RaidEvent.Update(raid(source = "99"))))
        assertEquals(OwnRaid.Unchanged, own.next(RaidEvent.Go(raid(source = "99"))))
    }
}

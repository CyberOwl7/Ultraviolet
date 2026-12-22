package app.ultraviolet.ui.chat

import app.ultraviolet.twitch.live.RewardState
import app.ultraviolet.twitch.publicapi.ChannelPoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardAvailabilityTest {
    private val now = 1_000_000L

    private fun reward(
        cost: Long = 100,
        paused: Boolean = false,
        inStock: Boolean = true,
        endsAt: Long? = null,
        cooldown: Int? = null,
        perUser: Int? = null,
    ) = ChannelPoints.Reward(
        "r", "Hydrate", cost, "", paused = paused, inStock = inStock,
        cooldownEndsAtMs = endsAt, cooldownSeconds = cooldown, maxPerUserPerStream = perUser,
    )

    private fun block(r: ChannelPoints.Reward, seen: StreamRedeems = StreamRedeems(), balance: Long? = 1_000, live: Boolean? = true, at: Long = now) =
        rewardBlock(r, balance, at, live, emptySet(), seen)

    @Test fun `free to redeem when nothing stands in the way`() {
        assertNull(block(reward()))
    }

    @Test fun `Twitch's own state shows before any tap`() {
        assertEquals(RewardBlock.Paused, block(reward(paused = true)))
        assertEquals(RewardBlock.SoldOut, block(reward(inStock = false)))
        assertEquals(RewardBlock.Resting(now + 5_000, exact = true), block(reward(endsAt = now + 5_000)))
        assertNull(block(reward(endsAt = now - 1)))
        assertEquals(RewardBlock.NeedsPoints(60), block(reward(cost = 100), balance = 40))
    }

    @Test fun `the viewer's own limit per stream counts their redemptions`() {
        val r = reward(perUser = 2)
        val once = StreamRedeems("s1").redeemed(r, now)
        assertNull(block(r, once))
        assertEquals(RewardBlock.MyLimit, block(r, once.redeemed(r, now)))
        // A new stream starts the count over; the same stream keeps it.
        val twice = once.redeemed(r, now)
        assertEquals(RewardBlock.MyLimit, block(r, twice.inStream("s1")))
        assertNull(block(r, twice.inStream("s2")))
    }

    @Test fun `counted before the stream was known, kept once it is`() {
        val r = reward(perUser = 1)
        assertEquals(RewardBlock.MyLimit, block(r, StreamRedeems().redeemed(r, now).inStream("s1")))
    }

    @Test fun `a redemption rests the reward at once for its cooldown`() {
        val r = reward(cooldown = 30)
        val seen = StreamRedeems().redeemed(r, now)
        assertEquals(RewardBlock.Resting(now + 30_000, exact = true), block(r, seen))
        assertNull(block(r, seen, at = now + 30_000))
    }

    @Test fun `refusals are remembered`() {
        val r = reward(cooldown = 120)
        assertEquals(RewardBlock.MyLimit, block(r, StreamRedeems().refused(r, "REWARD_MAX_PER_USER_PER_STREAM", now)))
        assertEquals(RewardBlock.SoldOut, block(r, StreamRedeems().refused(r, "REWARD_MAX_PER_STREAM", now)))
        assertEquals(RewardBlock.Paused, block(r, StreamRedeems().refused(r, "REWARD_DISABLED", now)))
        val resting = block(r, StreamRedeems().refused(r, "REWARD_GLOBAL_COOLDOWN", now))
        assertEquals(RewardBlock.Resting(now + 120_000, exact = false), resting)
        // Unknown codes teach nothing.
        assertNull(block(r, StreamRedeems().refused(r, "SOMETHING_ELSE", now)))
    }

    @Test fun `a guessed rest gives way to Twitch's fresh list, a limit doesn't`() {
        val r = reward(cooldown = 600)
        val seen = StreamRedeems().refused(r, "REWARD_GLOBAL_COOLDOWN", now)
        // Too fresh: Twitch's list may not have caught up yet.
        assertTrue(block(r, seen.settled(now + 1_000)) is RewardBlock.Resting)
        val later = now + StreamRedeems.SETTLE_MS
        assertNull(block(r, seen.settled(later), at = later))
        // Twitch's list says until when: that wins over the guess.
        assertEquals(RewardBlock.Resting(now + 9_000, exact = true), block(reward(cooldown = 600, endsAt = now + 9_000), seen))
        val limit = StreamRedeems().refused(r, "REWARD_MAX_PER_USER_PER_STREAM", now)
        assertEquals(RewardBlock.MyLimit, block(r, limit.settled(now + 3_600_000), at = now + 3_600_000))
    }

    @Test fun `sold out gives way once Twitch's fresh list has it in stock`() {
        val r = reward()
        val seen = StreamRedeems().refused(r, "NOT_IN_STOCK", now)
        val later = now + StreamRedeems.SETTLE_MS
        // Not read, still out of stock, its limit used up, or read too soon after the refusal: it stays.
        assertEquals(RewardBlock.SoldOut, block(r, seen.settled(later), at = later))
        assertEquals(RewardBlock.SoldOut, block(r, seen.settled(later, mapOf("r" to reward(inStock = false))), at = later))
        assertEquals(RewardBlock.SoldOut, block(r, seen.settled(later, mapOf("r" to r.copy(maxPerStream = 1, redeemedThisStream = 1))), at = later))
        assertEquals(RewardBlock.SoldOut, block(r, seen.settled(now + 1_000, mapOf("r" to r)), at = now + 1_000))
        assertNull(block(r, seen.settled(later, mapOf("r" to r)), at = later))
    }

    @Test fun `offline, rewards with a cooldown or limit are marked but can still be tried`() {
        val r = reward(cooldown = 60)
        val b = block(r, live = false)
        assertEquals(RewardBlock.ProbablyLiveOnly, b)
        assertTrue(b!!.soft)
        assertEquals(RewardBlock.LiveOnly, rewardBlock(r, 1_000, now, false, setOf("r"), StreamRedeems()))
        assertNull(block(reward(), live = false))
    }

    @Test fun `redemptions Twitch tells of count once, with the app's own`() {
        val r = reward(perUser = 2)
        // Redeemed here (counted by the app) and told by Twitch's events: still one.
        val here = StreamRedeems("s1").redeemed(r, now).told("r", "red-1")
        assertNull(block(r, here))
        // Another one on Twitch's page: two, the limit.
        assertEquals(RewardBlock.MyLimit, block(r, here.told("r", "red-2")))
        assertEquals(RewardBlock.MyLimit, block(r, StreamRedeems().told("r", "a").told("r", "b").told("r", "b")))
        assertNull(block(r, StreamRedeems().told("r", "a").told("r", "a")))
    }

    @Test fun `live reward states reach the list`() {
        val points = ChannelPoints("42", balance = 1_000, claimId = null, rewards = mapOf("r" to reward(cooldown = 60)))
        // Someone redeemed it: Twitch's message still has no end, the cooldown counts from the redemption.
        val redeemed = applyRewardState(points, RewardState("r", cooldownKnown = true, cooldownEndsAtMs = null), redeemedAtMs = now)!!
        assertEquals(RewardBlock.Resting(now + 60_000, exact = true), block(redeemed.rewards.getValue("r")))
        // The streamer paused it; then it sold out.
        val paused = applyRewardState(points, RewardState("r", paused = true), null)!!
        assertEquals(RewardBlock.Paused, block(paused.rewards.getValue("r")))
        // Not in stock: with a cooldown and no limit per stream that is a rest; with a limit, sold out.
        val gone = applyRewardState(points, RewardState("r", inStock = false), null)!!
        assertTrue(block(gone.rewards.getValue("r")) is RewardBlock.Resting)
        val limited = points.copy(rewards = mapOf("r" to reward(cooldown = 60).copy(maxPerStream = 5)))
        assertEquals(RewardBlock.SoldOut, block(applyRewardState(limited, RewardState("r", inStock = false), null)!!.rewards.getValue("r")))
        // An update that says it rests no more ends the rest; one that doesn't mention it keeps it.
        val resting = applyRewardState(points, RewardState("r", cooldownKnown = true, cooldownEndsAtMs = now + 5_000), null)!!
        assertEquals(RewardBlock.Resting(now + 5_000, exact = true), block(resting.rewards.getValue("r")))
        assertNull(block(applyRewardState(resting, RewardState("r", cooldownKnown = true), null)!!.rewards.getValue("r")))
        assertEquals(resting, applyRewardState(resting, RewardState("r"), null))
        // Unknown rewards change nothing.
        assertEquals(points, applyRewardState(points, RewardState("other", paused = true), null))
    }

    @Test fun `a cooldown counts down to its end even when Twitch says not in stock`() {
        // Redeemed here: Twitch's list read 1.5 s later says "not in stock" while the 10 s cooldown runs.
        val r = reward(cooldown = 10)
        val seen = StreamRedeems().redeemed(r, now)
        val resting = r.copy(inStock = false)
        assertEquals(RewardBlock.Resting(now + 10_000, exact = true), block(resting, seen, at = now + 2_000))
        assertEquals(RewardBlock.Resting(now + 10_000, exact = true), block(resting, seen.settled(now + 9_000), at = now + 9_000))
        // Twitch's own end wins and counts too.
        assertEquals(RewardBlock.Resting(now + 8_000, exact = true), block(resting.copy(cooldownEndsAtMs = now + 8_000), at = now + 2_000))
        // Not in stock with a cooldown and no limit per stream, end unknown: resting, not sold out.
        assertTrue(block(resting) is RewardBlock.Resting)
        // A limit per stream that is used up is sold out, cooldown or not.
        val used = ChannelPoints.Reward("r", "Hydrate", 100, "", inStock = false, cooldownSeconds = 10, maxPerStream = 3, redeemedThisStream = 3)
        assertEquals(RewardBlock.SoldOut, block(used, seen))
        // Limit not used up: the cooldown it is.
        assertEquals(RewardBlock.Resting(now + 10_000, exact = true), block(used.copy(redeemedThisStream = 1), seen, at = now + 2_000))
    }

    @Test fun `a known rest survives a list that doesn't mention it`() {
        val before = ChannelPoints("42", 1_000, null, mapOf("r" to reward(cooldown = 10, endsAt = now + 10_000)))
        val fresh = ChannelPoints("42", 1_000, null, mapOf("r" to reward(cooldown = 10).copy(inStock = false)))
        val kept = keepKnownRests(before, fresh, now + 2_000)
        assertEquals(now + 10_000, kept.rewards.getValue("r").cooldownEndsAtMs)
        assertEquals(RewardBlock.Resting(now + 10_000, exact = true), block(kept.rewards.getValue("r"), at = now + 2_000))
        // Ended rests and Twitch's own word aren't touched.
        assertEquals(fresh, keepKnownRests(before, fresh, now + 10_000))
        val told = ChannelPoints("42", 1_000, null, mapOf("r" to reward(cooldown = 10, endsAt = now + 4_000)))
        assertEquals(told, keepKnownRests(before, told, now + 2_000))
    }
}

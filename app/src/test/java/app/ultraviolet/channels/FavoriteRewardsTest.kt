package app.ultraviolet.channels

import app.ultraviolet.twitch.publicapi.ChannelPoints
import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteRewardsTest {
    private fun reward(id: String) = ChannelPoints.Reward(id, "Reward $id", 100, "")
    private val rewards = listOf(reward("a"), reward("b"), reward("c"))

    @Test fun `favorites and the switch are kept per channel`() {
        val all = FavoriteRewards.parse(setOf("1:a", "1:b", "2:c", "broken"), setOf("1", "3"))
        assertEquals(
            mapOf(
                "1" to ChannelFavoriteRewards(setOf("a", "b"), only = true),
                "2" to ChannelFavoriteRewards(setOf("c"), only = false),
                "3" to ChannelFavoriteRewards(emptySet(), only = true),
            ),
            all,
        )
        assertEquals(emptyMap<String, ChannelFavoriteRewards>(), FavoriteRewards.parse(null, null))
    }

    @Test fun `only favorites are shown with the switch on, in the list's order`() {
        assertEquals(rewards, ChannelFavoriteRewards(setOf("c")).visible(rewards))
        assertEquals(listOf("a", "c"), ChannelFavoriteRewards(setOf("c", "a", "gone"), only = true).visible(rewards).map { it.id })
        assertEquals(emptyList<ChannelPoints.Reward>(), ChannelFavoriteRewards(only = true).visible(rewards))
    }
}

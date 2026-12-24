package app.ultraviolet.mod

import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModTypes
import app.ultraviolet.twitch.moderation.UserRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AllQueuesTest {
    private fun user(id: String) = UserRef(id, "user$id", "User$id")
    private fun at(minute: Int) = "2026-12-24T10:%02d:00Z".format(minute)

    private fun held(channel: String, id: String, minute: Int) =
        ModEvent.AutoModHeld(channel, id, user("1"), "text", "automod", "swearing", 2, at(minute))

    private fun request(id: String, minute: Int) =
        UnbanRequest(id = id, broadcasterId = "b", userId = "9", userLogin = "nine", userName = "Nine", text = "sorry", status = "pending", createdAt = at(minute))

    private fun suspicious(channel: String, userId: String, messageId: String, minute: Int) =
        ModEvent.SuspiciousMessage(channel, user(userId), "active_monitoring", emptyList(), "unknown", emptyList(), messageId, "hi", at(minute))

    private val feeds = mapOf(
        "a" to ChannelModFeed(
            autoMod = listOf(held("a", "m2", 30), held("a", "m1", 10)),
            suspicious = listOf(suspicious("a", "5", "s3", 40), suspicious("a", "6", "s2", 25), suspicious("a", "5", "s1", 5)),
        ),
        "b" to ChannelModFeed(unbanRequests = listOf(request("r1", 20)), suspicious = listOf(suspicious("b", "5", "s4", 35))),
    )

    @Test fun `all channels in one list, newest first, a suspicious user once per channel`() {
        val items = AllQueues.merge(feeds)
        assertEquals(listOf("s:a:5", "s:b:5", "a:m2", "s:a:6", "u:b:r1", "a:m1"), items.map { it.key })
        assertEquals(listOf("a", "b", "a", "a", "b", "a"), items.map { it.channelId })
        assertEquals(2, (items.first() as QueueItem.Suspect).count)
        assertEquals("s3", (items.first() as QueueItem.Suspect).message.messageId)
    }

    @Test fun `a suspicious user put away comes back with their next message`() {
        assertTrue(AllQueues.merge(feeds, seen = setOf("s3")).none { it.key == "s:a:5" })
        val later = feeds + ("a" to feeds.getValue("a").run { copy(suspicious = listOf(suspicious("a", "5", "s9", 50)) + suspicious) })
        assertEquals("s:a:5", AllQueues.merge(later, seen = setOf("s3")).first().key)
    }

    @Test fun `the queues of the most channels leave room for open chats on Twitch's one connection`() {
        assertEquals(5, ModTypes.queues.size)
        assertTrue(ModTypes.queues.size * AllQueues.MAX_CHANNELS + 4 * 30 <= 300)
    }
}

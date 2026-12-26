package app.ultraviolet.events

import app.ultraviolet.twitch.events.ChannelNow
import app.ultraviolet.twitch.events.ChannelNowGql
import app.ultraviolet.twitch.events.EventBook
import app.ultraviolet.ui.events.EventItem
import app.ultraviolet.ui.events.EventsViewModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What becomes a page of the strip, with core's sample of Twitch's answer. */
class EventItemsTest {
    private val sample = File("../core/twitch/src/test/resources/events/channel-now.json").readText()
    private val book = EventBook.parse("""{"bars": [{"id": "x", "title": "X"}]}""")
    private val bar = LiveBar(book.bars.single(), emptyMap())

    private fun now(at: Long): ChannelNow =
        ChannelNowGql.parse(Json.parseToJsonElement(sample).jsonObject.getValue("data").jsonObject.getValue("channel").jsonObject, at)

    private fun items(at: Long) = EventsViewModel.items(EventsNow(now(0), book, listOf(bar)), emptyList(), "100", at)

    @Test fun `Twitch's own event comes first and every page can be closed by itself`() {
        val items = items(at = 0)
        assertTrue(items.first() is EventItem.Gifts)
        assertTrue(items[1] is EventItem.Bar)
        assertEquals(items.size, items.map { it.key }.toSet().size)
    }

    @Test fun `what has ended leaves by itself`() {
        val items = items(at = Long.MAX_VALUE)
        assertTrue(items.none { it is EventItem.Gifts })
        assertTrue(items.any { it is EventItem.Goal } && items.any { it is EventItem.Board })
    }
}

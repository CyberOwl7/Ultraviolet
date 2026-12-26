package app.ultraviolet.twitch

import app.ultraviolet.twitch.publicapi.ModUserLogs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Built from Twitch's schema: a real answer needs a moderator's login. */
class ModUserLogsTest {
    private fun parse(json: String) = ModUserLogs.parse(Json.parseToJsonElement(json).jsonObject)

    private fun page(edges: String, next: Boolean) =
        """{"viewerCardModLogs":{"messages":{"count":3,"pageInfo":{"hasNextPage":$next},"edges":[$edges]},"comments":null}}"""

    @Test fun `messages, held ones, actions and comments`() {
        val logs = parse(
            """{"viewerCardModLogs":{"messages":{"count":4,"pageInfo":{"hasNextPage":true},"edges":[
              {"cursor":"a","node":{"__typename":"ViewerCardModLogsModActionsMessage","timestamp":"2026-12-25T10:03:00Z","content":{"fallbackString":"Timed out by mia for 600 seconds"}}},
              {"cursor":"b","node":{"__typename":"ViewerCardModLogsCaughtMessage","id":"h","sentAt":"2026-12-25T10:02:00Z","category":"swearing","status":"DENIED","resolver":{"login":"mia","displayName":"Mia"},"content":{"text":"rude"}}},
              {"cursor":"c","node":{"__typename":"ViewerCardModLogsChatMessage","id":"m","sentAt":"2026-12-25T10:01:00Z","isDeleted":true,"content":{"text":"hi"}}},
              {"cursor":"d","node":{"__typename":"SomethingNew"}}
            ]},"comments":{"edges":[{"node":{"id":"c1","text":"keep an eye on them","timestamp":"2026-12-01T10:00:00Z","author":{"login":"mia","displayName":""}}}]}}}""",
        )
        assertEquals(
            listOf(
                ModUserLogs.Action("2026-12-25T10:03:00Z Timed out by mia for 600 seconds", "2026-12-25T10:03:00Z", "Timed out by mia for 600 seconds"),
                ModUserLogs.Held("h", "2026-12-25T10:02:00Z", "rude", "swearing", "DENIED", "Mia"),
                ModUserLogs.Message("m", "2026-12-25T10:01:00Z", "hi", deleted = true),
            ),
            logs.entries,
        )
        assertEquals("d", logs.next)
        assertEquals(listOf(ModUserLogs.Comment("c1", "2026-12-01T10:00:00Z", "mia", "keep an eye on them")), logs.comments)
    }

    @Test fun `a page joins the one before, without saying anything twice`() {
        fun message(id: String) = """{"cursor":"$id","node":{"__typename":"ViewerCardModLogsChatMessage","id":"$id","sentAt":"","isDeleted":false,"content":{"text":"$id"}}}"""
        val both = parse(page(message("a") + "," + message("b"), next = true)) + parse(page(message("b") + "," + message("c"), next = false))
        assertEquals(listOf("a", "b", "c"), both.entries.map { it.id })
        assertNull(both.next)
    }

    @Test fun `the same action twice on a page is there once`() {
        val action = """{"cursor":"a","node":{"__typename":"ViewerCardModLogsModActionsMessage","timestamp":"t","content":{"fallbackString":"Timed out"}}}"""
        assertEquals(1, parse(page("$action,$action", next = false)).entries.size)
    }

    @Test fun `refused`() {
        val e = assertThrows(TwitchApiException::class.java) { parse("""{"viewerCardModLogs":{"messages":{"code":"FORBIDDEN"}}}""") }
        assertEquals(true, e.message!!.contains("FORBIDDEN"))
        assertThrows(TwitchApiException::class.java) { parse("""{"viewerCardModLogs":null}""") }
    }
}

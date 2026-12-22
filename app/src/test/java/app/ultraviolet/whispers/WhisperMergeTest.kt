package app.ultraviolet.whispers

import app.ultraviolet.twitch.gql.HistoryThread
import app.ultraviolet.twitch.gql.HistoryWhisper
import app.ultraviolet.whispers.Whispers.Companion.mergeLines
import app.ultraviolet.whispers.Whispers.Companion.sinceDeleted
import app.ultraviolet.whispers.Whispers.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhisperMergeTest {
    @Test
    fun `history from Twitch goes in time order around the lines on the phone`() {
        val local = listOf(Line(false, "live one", 5_000))
        val twitch = listOf(Line(false, "old", 1_000, id = "a"), Line(true, "older reply", 2_000, id = "b"))
        assertEquals(listOf("old", "older reply", "live one"), mergeLines(local, twitch).map { it.text })
    }

    @Test
    fun `a whisper seen live or sent from here is kept once when Twitch has it too`() {
        val local = listOf(Line(true, "hey", 10_000), Line(false, "yo", 20_000))
        val twitch = listOf(Line(true, "hey", 12_000, id = "a"), Line(false, "yo", 19_000, id = "b"))
        assertEquals(twitch, mergeLines(local, twitch))
    }

    @Test
    fun `the same text much later is another whisper`() {
        val local = listOf(Line(false, "gg", 0))
        val twitch = listOf(Line(false, "gg", 3_600_000, id = "a"))
        assertEquals(2, mergeLines(local, twitch).size)
    }

    @Test
    fun `reading the same page twice changes nothing`() {
        val twitch = listOf(Line(false, "a", 1, id = "1"), Line(true, "b", 2, id = "2"))
        val once = mergeLines(emptyList(), twitch)
        assertEquals(once, mergeLines(once, twitch))
    }

    @Test
    fun `a deleted conversation comes back only with what was written since`() {
        fun whisper(id: String, at: Long) = HistoryWhisper(id, "7", id, at)
        val thread = HistoryThread("7", "sam", "Sam", listOf(whisper("a", 1_000), whisper("b", 2_000)), olderCursor = "c")
        assertNull(sinceDeleted(thread, 2_000))
        val rest = sinceDeleted(thread, 1_500)
        assertEquals(listOf("b"), rest?.whispers?.map { it.id })
        assertNull(rest?.olderCursor)
        assertEquals(thread, sinceDeleted(thread, 500))
    }
}

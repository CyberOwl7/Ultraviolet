package app.ultraviolet.notify

import app.ultraviolet.twitch.helix.Stream
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamAlertsTest {
    private fun stream(id: String, game: String, title: String, tags: List<String> = emptyList()) =
        Stream(id = "s$id", userId = id, userLogin = "u$id", userName = "U$id", gameName = game, title = title, tags = tags)

    @Test
    fun categoryMatchesWholeNameInAnyCase() {
        val rules = StreamAlerts.Rules(categories = "just chatting\n  \nElden Ring")
        val m = StreamAlerts.matches(listOf(stream("1", "Just Chatting", "hi"), stream("2", "Elden Ring Nightreign", "x")), rules)
        assertEquals(listOf("1|just chatting"), m.map { it.key })
    }

    @Test
    fun wordMatchesTitleOrTag() {
        val rules = StreamAlerts.Rules(words = "drops\nSubathon")
        val m = StreamAlerts.matches(
            listOf(stream("1", "G", "DROPS enabled!"), stream("2", "G", "chill", tags = listOf("subathon")), stream("3", "G", "nothing")),
            rules,
        )
        assertEquals(listOf("1|w:drops", "2|w:Subathon"), m.map { it.key })
    }

    @Test
    fun wordMatchesWholeWordsOnlyWithWildcards() {
        val rules = StreamAlerts.Rules(words = "art\ndrop*")
        val m = StreamAlerts.matches(
            listOf(stream("1", "G", "Starting soon"), stream("2", "G", "Pixel art!"), stream("3", "G", "Dropping in"), stream("4", "G", "airdrops")),
            rules,
        )
        assertEquals(listOf("2|w:art", "3|w:drop*"), m.map { it.key })
    }

    @Test
    fun duplicateLinesCountOnce() {
        assertEquals(listOf("drops"), StreamAlerts.Rules(words = "drops\nDrops\n drops ").wordList)
    }
}

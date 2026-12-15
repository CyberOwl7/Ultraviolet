package app.ultraviolet.notify

import app.ultraviolet.twitch.helix.Stream
import org.junit.Assert.assertEquals
import org.junit.Test

class GoLiveFilterTest {
    private fun stream(id: String, game: String = "Elden Ring") =
        Stream(id = "s$id", userId = id, userLogin = "u$id", userName = "U$id", gameName = game)

    private val live = listOf(stream("1"), stream("2", "Just Chatting"), stream("3"))
    private val now = 10L * 60 * 60 * 1000

    private fun ids(
        prefs: NotifyPrefs,
        hidden: Set<String> = emptySet(),
        quiet: Boolean = false,
        last: Map<String, Long> = emptyMap(),
    ) = GoLiveFilter.pick(live, prefs, hidden, quiet, last, now).show.map { it.userId }

    @Test fun `defaults announce everyone not muted or hidden`() {
        assertEquals(listOf("1", "2", "3"), ids(NotifyPrefs()))
        assertEquals(listOf("3"), ids(NotifyPrefs(muted = mapOf("1" to "u1")), hidden = setOf("2")))
    }

    @Test fun `favorites only`() {
        val p = NotifyPrefs(scope = NotifyScope.Favorites, favorites = mapOf("2" to "u2"))
        val pick = GoLiveFilter.pick(live, p, emptySet(), false, emptyMap(), now)
        assertEquals(listOf("2"), pick.show.map { it.userId })
        assertEquals(setOf("2"), pick.favorites)
    }

    @Test fun `favorites are marked in all mode too`() {
        val pick = GoLiveFilter.pick(live, NotifyPrefs(favorites = mapOf("3" to "u3")), emptySet(), false, emptyMap(), now)
        assertEquals(listOf("1", "2", "3"), pick.show.map { it.userId })
        assertEquals(setOf("3"), pick.favorites)
    }

    @Test fun `muted favorite stays muted`() {
        assertEquals(listOf("1", "3"), ids(NotifyPrefs(favorites = mapOf("2" to "u2"), muted = mapOf("2" to "u2"))))
    }

    @Test fun `skipped categories in any case`() {
        assertEquals(listOf("1", "3"), ids(NotifyPrefs(skipCategories = " just chatting \n\n")))
    }

    @Test fun `quiet hours hold back all but favorites that break through`() {
        val favs = mapOf("1" to "u1")
        assertEquals(emptyList<String>(), ids(NotifyPrefs(favorites = favs), quiet = true))
        assertEquals(listOf("1"), ids(NotifyPrefs(favorites = favs, favoritesBreakQuiet = true), quiet = true))
    }

    @Test fun `cooldown holds back a recent repeat`() {
        val last = mapOf("1" to now - 30 * 60_000L, "2" to now - 61 * 60_000L)
        assertEquals(listOf("2", "3"), ids(NotifyPrefs(cooldownMinutes = 60), last = last))
        assertEquals(listOf("1", "2", "3"), ids(NotifyPrefs(cooldownMinutes = 0), last = last))
    }
}

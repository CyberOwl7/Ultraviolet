package app.ultraviolet.multi

import app.ultraviolet.playback.Ear
import app.ultraviolet.twitch.TwitchJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MultiGroupsTest {
    private val setup = MultiViewSetup(
        logins = listOf("a", "b", "c"), layout = MultiLayout.Focus, audio = 1, alsoHeard = setOf("c"),
        ears = mapOf("b" to Ear.Left), linedUp = true, delays = mapOf("b" to 1_500L, "c" to -500L),
    )

    @Test fun `a group keeps everything about how its streams are shown`() {
        val text = TwitchJson.encodeToString(MultiGroup.serializer(), MultiGroup("Race day", setup))
        assertEquals(MultiGroup("Race day", setup), TwitchJson.decodeFromString(MultiGroup.serializer(), text))
    }

    @Test fun `the same name replaces, whatever its capitals, and the latest comes first`() {
        val groups = listOf("one", "two", "three").map { MultiGroup(it, setup) }
        val after = MultiStreams.withGroup(groups, MultiGroup("TWO", setup.copy(logins = listOf("x"))))
        assertEquals(listOf("TWO", "one", "three"), after.map { it.name })
        assertEquals(listOf("x"), after.first().setup.logins)
    }

    @Test fun `a group from a backup is made fit to show, or left out`() {
        val group = MultiGroup("g", setup)
        assertSame(group, MultiStreams.usable(group))
        val odd = MultiGroup("g", MultiViewSetup(logins = listOf("a", "not valid!", "a", "b", "c", "d", "e"), audio = 6))
        assertEquals(listOf("a", "b", "c", "d"), MultiStreams.usable(odd)!!.setup.logins)
        assertEquals(3, MultiStreams.usable(odd)!!.setup.audio)
        assertNull(MultiStreams.usable(MultiGroup("g", MultiViewSetup(logins = listOf("!")))))
    }

    @Test fun `delays are read leniently, and go with their stream`() {
        assertEquals(mapOf("a" to 1_500L, "b" to -500L), MultiStreams.parseDelays("a:1500,b:-500,c:x,,d"))
        assertEquals(emptyMap<String, Long>(), MultiStreams.parseDelays(null))
        // Another channel in the tile shows the event at another time.
        assertEquals(mapOf("c" to -500L), MultiStreams.withReplaced(setup, "b", "x").delays)
        assertEquals(mapOf("c" to -500L), MultiStreams.withReplaced(setup, "b", "a").delays)
    }
}

package app.ultraviolet.multi

import app.ultraviolet.playback.Ear
import org.junit.Assert.assertEquals
import org.junit.Test

class MultiReplaceTest {
    private val setup = MultiViewSetup(
        logins = listOf("a", "b", "c"), audio = 1, alsoHeard = setOf("c"), ears = mapOf("b" to Ear.Left, "c" to Ear.Right),
    )

    @Test fun `the raided channel takes the raider's place, heard and in its ear`() {
        val s = MultiStreams.withReplaced(setup, "b", "x")
        assertEquals(listOf("a", "x", "c"), s.logins)
        assertEquals(setOf("x", "c"), s.heard)
        assertEquals(Ear.Left, s.ear("x"))
    }

    @Test fun `an also-heard stream stays heard`() {
        val s = MultiStreams.withReplaced(setup, "c", "x")
        assertEquals(setOf("b", "x"), s.heard)
        assertEquals(Ear.Right, s.ear("x"))
    }

    @Test fun `a raid into a channel already in the view just drops the raider`() {
        val s = MultiStreams.withReplaced(setup, "b", "a")
        assertEquals(listOf("a", "c"), s.logins)
        assertEquals(setOf("c"), s.heard)
    }

    @Test fun `the raided channel already in the view is heard when only the raider was`() {
        val s = MultiStreams.withReplaced(setup.copy(alsoHeard = emptySet()), "b", "c")
        assertEquals(listOf("a", "c"), s.logins)
        assertEquals(setOf("c"), s.heard)
        // All muted stays muted.
        val muted = MultiStreams.withReplaced(setup.copy(audio = -1, alsoHeard = emptySet()), "b", "c")
        assertEquals(emptySet<String>(), muted.heard)
    }

    @Test fun `unknown or invalid names change nothing`() {
        assertEquals(setup, MultiStreams.withReplaced(setup, "zz", "x"))
        assertEquals(setup, MultiStreams.withReplaced(setup, "a", "not valid!"))
    }
}

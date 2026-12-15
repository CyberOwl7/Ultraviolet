package app.ultraviolet.multi

import app.ultraviolet.playback.Ear
import org.junit.Assert.assertEquals
import org.junit.Test

class MultiAudioTest {
    private val setup = MultiViewSetup(logins = listOf("a", "b", "c"), audio = 0)

    @Test fun `one stream heard by default`() {
        assertEquals(setOf("a"), setup.heard)
    }

    @Test fun `another can be heard too`() {
        val s = MultiStreams.withHeard(setup, "c", true)
        assertEquals(setOf("a", "c"), s.heard)
        assertEquals(0, s.audio)
    }

    @Test fun `muting the first heard hands its place to another heard one`() {
        val s = MultiStreams.withHeard(MultiStreams.withHeard(setup, "c", true), "a", false)
        assertEquals(setOf("c"), s.heard)
        assertEquals(2, s.audio)
    }

    @Test fun `every stream can be muted, and heard again`() {
        val muted = MultiStreams.withHeard(setup, "a", false)
        assertEquals(emptySet<String>(), muted.heard)
        val back = MultiStreams.withHeard(muted, "b", true)
        assertEquals(setOf("b"), back.heard)
        assertEquals(1, back.audio)
    }

    @Test fun `ears are parsed leniently`() {
        assertEquals(
            mapOf("a" to Ear.Left, "c" to Ear.Right),
            MultiStreams.parseEars("a:Left,b:Both,c:Right,:Left,d:Nowhere,"),
        )
        assertEquals(Ear.Both, MultiViewSetup(ears = mapOf("a" to Ear.Left)).ear("b"))
    }

    @Test fun `split ears alternates the heard streams, and a second split puts them back in both`() {
        val two = MultiStreams.withHeard(setup, "c", true)
        val split = MultiStreams.withEarsSplit(two)
        assertEquals(Ear.Left, split.ear("a"))
        assertEquals(Ear.Both, split.ear("b"))
        assertEquals(Ear.Right, split.ear("c"))
        assertEquals(emptyMap<String, Ear>(), MultiStreams.withEarsSplit(split).ears)
        assertEquals(setup, MultiStreams.withEarsSplit(setup))
    }
}

package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.Cheermote
import app.ultraviolet.twitch.helix.HelixData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CheermoteTest {
    private val json = """
        {"data":[{"prefix":"Cheer","type":"global_first_party","order":1,"is_charitable":false,"tiers":[
          {"min_bits":1,"id":"1","color":"#979797","can_cheer":true,"show_in_bits_card":true,"images":{
            "dark":{"animated":{"1":"d-a-1-1","2":"d-a-1-2","4":"d-a-1-4"},"static":{"2":"d-s-1-2"}},
            "light":{"animated":{"2":"l-a-1-2"},"static":{"2":"l-s-1-2"}}}},
          {"min_bits":100,"id":"100","color":"#9c3ee8","can_cheer":true,"show_in_bits_card":true,"images":{
            "dark":{"animated":{"1":"d-a-100-1","1.5":"d-a-100-1.5","2":"d-a-100-2","3":"d-a-100-3","4":"d-a-100-4"}}}},
          {"min_bits":1000,"id":"1000","color":"#1db2a5","images":{}}
        ]}]}
    """.trimIndent()

    private val cheer: Cheermote = TwitchJson.decodeFromString(HelixData.serializer(Cheermote.serializer()), json).data.single()

    @Test
    fun theTierBitsReach() {
        assertTrue(cheer.isGlobal)
        assertEquals(1, cheer.tierFor(50)?.minBits)
        assertEquals(100, cheer.tierFor(100)?.minBits)
        assertEquals(100, cheer.tierFor(999)?.minBits)
        assertEquals(1000, cheer.tierFor(250_000)?.minBits)
        assertEquals("#9c3ee8", cheer.tierFor(150)?.color)
    }

    @Test
    fun imageForThemeAnimationAndScale() {
        val t100 = cheer.tierFor(100)!!
        assertEquals("d-a-100-2", t100.url(dark = true, scale = 2))
        assertEquals("d-a-100-4", t100.url(dark = true, scale = 4))
        // No light images: the dark ones rather than none.
        assertEquals("d-a-100-3", t100.url(dark = false, scale = 3))
        val t1 = cheer.tierFor(1)!!
        assertEquals("l-a-1-2", t1.url(dark = false, scale = 2))
        assertEquals("d-s-1-2", t1.url(dark = true, animated = false, scale = 2))
        // A scale it lacks: the largest below it.
        assertEquals("d-a-1-2", t1.url(dark = true, scale = 3))
    }
}

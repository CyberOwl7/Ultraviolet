package app.ultraviolet.twitch

import app.ultraviolet.twitch.FakeParts.pieces
import app.ultraviolet.twitch.playback.PartSound
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** A muted part of a past video gets its sound from the file of another quality. */
class PartSoundTest {
    /** The network hands files over in stretches of any length. */
    private val stretches = listOf(1, 7, 188, 1000, 1 shl 20)

    private fun soundOf(extension: String, file: ByteArray, stretch: Int = 1000): PartSound? {
        val reader = PartSound.reader(extension)
        feed(file, stretch, reader::add)
        return reader.sound()
    }

    private fun swap(extension: String, file: ByteArray, sound: PartSound, stretch: Int = 1000, fits: Boolean? = true): ByteArray {
        val out = ByteArrayOutputStream()
        val swap = PartSound.swap(extension, sound)
        feed(file, stretch) { bytes, n -> swap.add(bytes, n, out) }
        swap.finish(out)
        assertEquals(fits, swap.fits)
        return out.toByteArray()
    }

    /** From one array that is used again and again, with old bytes behind what is new. */
    private fun feed(file: ByteArray, stretch: Int, add: (ByteArray, Int) -> Unit) {
        val bytes = ByteArray(stretch + 10) { 0x47 }
        for (at in file.indices step stretch) {
            val n = minOf(stretch, file.size - at)
            file.copyInto(bytes, 0, at, at + n)
            add(bytes, n)
        }
    }

    private val tsPicture = pieces("picture", 900_000, 3_000, 40, length = 900)
    private val tsSilent = FakeParts.ts(tsPicture, pieces("-", 901_000, 5_760, 20, length = 40), counter = 11)
    private val tsSound = pieces("music", 901_000, 5_760, 20)

    @Test fun `a ts file gets the sound of another quality`() {
        val original = FakeParts.ts(emptyList(), tsSound, pictureId = 0x101, soundId = 0x144)
        for (stretch in stretches) {
            val got = FakeParts.ts(swap("ts", tsSilent, soundOf("ts", original, stretch)!!, stretch))
            assertEquals("by $stretch", tsPicture, got.picture)
            assertEquals("by $stretch", tsSound, got.sound)
        }
    }

    @Test fun `the sound comes into a ts file where its own was`() {
        val sound = pieces("music", 901_000, 3_000, 40)
        val file = swap("ts", FakeParts.ts(tsPicture, sound.map { it.copy(data = "-") }), soundOf("ts", FakeParts.ts(tsPicture, sound))!!)
        // Half of the file has half of the sound, so that the player needn't load all of it first.
        val half = FakeParts.ts(file.copyOf(file.size / 188 / 2 * 188))
        assertEquals(half.picture.size.toDouble(), half.sound.size.toDouble(), 1.0)
        assertTrue(half.sound.size in 10..30)
    }

    @Test fun `times that start over in the middle of a ts file`() {
        val picture = tsPicture.map { it.copy(time = (it.time - 930_000) and 0x1FFFFFFFF) }
        val sound = tsSound.map { it.copy(time = (it.time - 930_000) and 0x1FFFFFFFF) }
        val silent = FakeParts.ts(picture, sound.map { it.copy(data = "-") })
        val got = FakeParts.ts(swap("ts", silent, soundOf("ts", FakeParts.ts(emptyList(), sound))!!))
        assertEquals(picture, got.picture)
        assertEquals(sound, got.sound)
    }

    @Test fun `a ts file of another moment stays as it is`() {
        val other = soundOf("ts", FakeParts.ts(emptyList(), pieces("music", 1_801_000, 5_760, 20)))!!
        for (stretch in stretches) assertArrayEquals(tsSilent, swap("ts", tsSilent, other, stretch, fits = false))
    }

    private val mp4Picture = pieces("picture", 5_000_000_000, 100_000, 20, length = 900)
    private val mp4Silent = FakeParts.mp4(mp4Picture, pieces("-", 240_000_000, 2_048, 20, length = 40))
    private val mp4Sound = pieces("music", 240_000_000, 2_048, 20)

    @Test fun `an mp4 file gets the sound of another quality`() {
        for (soundFirst in listOf(true, false)) {
            val original = FakeParts.mp4(pieces("other", 5_000_000_000, 100_000, 20), mp4Sound, soundFirst)
            for (stretch in stretches) {
                val got = FakeParts.mp4(swap("mp4", mp4Silent, soundOf("mp4", original, stretch)!!, stretch))
                assertEquals("by $stretch", mp4Picture, got.picture)
                assertEquals("by $stretch", mp4Sound, got.sound)
            }
        }
    }

    @Test fun `an mp4 file gets the sound of a file with only sound`() {
        val got = FakeParts.mp4(swap("mp4", mp4Silent, soundOf("mp4", FakeParts.mp4(emptyList(), mp4Sound))!!))
        assertEquals(mp4Picture, got.picture)
        assertEquals(mp4Sound, got.sound)
    }

    @Test fun `an mp4 file of another moment stays as it is`() {
        val other = soundOf("mp4", FakeParts.mp4(emptyList(), pieces("music", 240_480_000, 2_048, 20)))!!
        for (stretch in stretches) assertArrayEquals(mp4Silent, swap("mp4", mp4Silent, other, stretch, fits = false))
    }

    @Test fun `a file that isn't what its name says goes through unchanged`() {
        val page = "<html>Not a video at all</html>".repeat(40).encodeToByteArray()
        for (stretch in stretches) {
            assertNull(soundOf("ts", page, stretch))
            assertNull(soundOf("mp4", page, stretch))
            assertArrayEquals(page, swap("ts", page, soundOf("ts", FakeParts.ts(emptyList(), tsSound))!!, stretch, fits = null))
            assertArrayEquals(page, swap("mp4", page, soundOf("mp4", FakeParts.mp4(emptyList(), mp4Sound))!!, stretch, fits = null))
        }
    }

    @Test fun `no sound is taken from a file that broke off or has none`() {
        val whole = FakeParts.mp4(emptyList(), mp4Sound)
        assertNull(soundOf("mp4", whole.copyOf(whole.size - 5)))
        assertNull(soundOf("mp4", FakeParts.mp4(mp4Picture, emptyList())))
        assertNull(soundOf("ts", FakeParts.ts(tsPicture, emptyList())))
        assertNull(soundOf("ts", ByteArray(0)))
        assertNull(soundOf("mp4", ByteArray(0)))
    }

    @Test fun `a file that breaks off is passed on up to there`() {
        val sound = soundOf("ts", FakeParts.ts(emptyList(), tsSound))!!
        val end = byteArrayOf(0x47, 1, 2, 3)
        val got = swap("ts", tsSilent + end, sound)
        assertArrayEquals(end, got.copyOfRange(got.size - 4, got.size))
        assertEquals(tsPicture, FakeParts.ts(got.copyOf(got.size - 4)).picture)
    }

    @Test fun `random bytes don't break anything`() {
        val random = java.util.Random(4)
        val ts = soundOf("ts", FakeParts.ts(emptyList(), tsSound))!!
        val mp4 = soundOf("mp4", FakeParts.mp4(emptyList(), mp4Sound))!!
        repeat(3000) {
            for ((extension, file, sound) in listOf(Triple("ts", tsSilent, ts), Triple("mp4", mp4Silent, mp4))) {
                val damaged = file.copyOf(file.size / 4)
                repeat(1 + random.nextInt(8)) { damaged[random.nextInt(if (it % 2 == 0) 400 else damaged.size)] = random.nextInt().toByte() }
                soundOf(extension, damaged)
                val swap = PartSound.swap(extension, sound)
                feed(damaged, 1000) { bytes, n -> swap.add(bytes, n, ByteArrayOutputStream()) }
                swap.finish(ByteArrayOutputStream())
            }
        }
    }
}

package app.ultraviolet.twitch

import java.io.ByteArrayOutputStream

/**
 * Small files put together like the 10 s parts of Twitch's past videos: a picture and a sound, each in pieces with a time.
 * Reading one back ([ts], [mp4]) is done the way a player does it, without the app's own code.
 */
internal object FakeParts {
    /** [time] in the units of its track; [data] is what the piece holds. */
    data class Piece(val time: Long, val data: String)

    class Read(val picture: List<Piece>, val sound: List<Piece>)

    /** [count] pieces from [time] on, [step] apart, named after [name]. Of different lengths, as real ones are. */
    fun pieces(name: String, time: Long, step: Long, count: Int, length: Int = 300): List<Piece> =
        (0 until count).map { Piece(time + it * step, "$name$it ".repeat(length / 5 + it * 13).trim()) }

    // MPEG-TS

    private const val TABLES = 0x100

    /** The sound comes a little after the picture it goes with, as it does in real files. */
    fun ts(picture: List<Piece>, sound: List<Piece>, pictureId: Int = 0x101, soundId: Int = 0x102, counter: Int = 0): ByteArray {
        val counters = hashMapOf(soundId to counter)
        val out = ByteArrayOutputStream()
        fun packets(id: Int, data: ByteArray) {
            var at = 0
            while (at < data.size) {
                val n = minOf(184, data.size - at)
                val count = counters.merge(id, 1, Int::plus)!! - 1
                val fill = 184 - n
                out.write(0x47)
                out.write((if (at == 0) 0x40 else 0) or (id shr 8))
                out.write(id and 0xFF)
                out.write((if (fill > 0) 0x30 else 0x10) or (count and 0x0F))
                if (fill > 0) out.write(fill - 1)
                if (fill > 1) out.write(0)
                repeat(fill - 2) { out.write(0xFF) }
                out.write(data, at, n)
                at += n
            }
        }
        fun u16(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())
        fun table(type: Int, content: ByteArray) = byteArrayOf(0, type.toByte()) + u16(0xB000 or (content.size + 4)) + content + ByteArray(4)
        fun unit(id: Int, stream: Int, piece: Piece) {
            val t = piece.time
            val time = byteArrayOf((0x21 or (t shr 29 and 0x0E).toInt()).toByte()) + u16((t shr 14 and 0xFFFE).toInt() or 1) + u16((t shl 1 and 0xFFFE).toInt() or 1)
            packets(id, byteArrayOf(0, 0, 1, stream.toByte(), 0, 0, 0x80.toByte(), 0x80.toByte(), 5) + time + piece.data.encodeToByteArray())
        }
        packets(0, table(0, u16(1) + byteArrayOf(0xC1.toByte(), 0, 0) + u16(1) + u16(0xE000 or TABLES)))
        val streams = byteArrayOf(0x1B) + u16(0xE000 or pictureId) + u16(0xF000) + byteArrayOf(0x0F) + u16(0xE000 or soundId) + u16(0xF000)
        packets(TABLES, table(2, u16(1) + byteArrayOf(0xC1.toByte(), 0, 0) + u16(0xE000 or pictureId) + u16(0xF000) + streams))
        for (i in 0 until maxOf(picture.size, sound.size)) {
            picture.getOrNull(i)?.let { unit(pictureId, 0xE0, it) }
            sound.getOrNull(i)?.let { unit(soundId, 0xC0, it) }
        }
        return out.toByteArray()
    }

    /** Fails when a packet is missing or numbered wrong, which players take for a gap. */
    fun ts(file: ByteArray, pictureId: Int = 0x101, soundId: Int = 0x102): Read {
        val units = HashMap<Int, MutableList<ByteArrayOutputStream>>()
        val counters = HashMap<Int, Int>()
        check(file.size % 188 == 0) { "${file.size} bytes" }
        for (at in file.indices step 188) {
            fun b(i: Int) = file[at + i].toInt() and 0xFF
            check(b(0) == 0x47)
            val id = (b(1) and 0x1F shl 8) or b(2)
            counters.put(id, b(3) and 0x0F)?.let { check((it + 1) and 0x0F == b(3) and 0x0F) { "packet of $id numbered ${b(3) and 0x0F} after $it" } }
            val from = if (b(3) and 0x20 != 0) 5 + b(4) else 4
            val list = units.getOrPut(id) { mutableListOf() }
            if (b(1) and 0x40 != 0) list += ByteArrayOutputStream()
            list.last().write(file, at + from, 188 - from)
        }
        fun read(id: Int) = units[id].orEmpty().map { unit ->
            val u = unit.toByteArray()
            fun b(i: Int) = u[i].toLong() and 0xFF
            val time = (b(9) shr 1 and 7 shl 30) or (b(10) shl 22) or (b(11) shr 1 shl 15) or (b(12) shl 7) or (b(13) shr 1)
            Piece(time, String(u, 14, u.size - 14))
        }
        check(units.keys == setOf(0, TABLES, pictureId, soundId)) { "${units.keys}" }
        return Read(read(pictureId), read(soundId))
    }

    // Fragmented MP4

    private const val SOUND = 1
    private const val PICTURE = 2

    /** Each fragment has one piece of picture and one of sound, both listed in its head; what comes first there varies. */
    fun mp4(picture: List<Piece>, sound: List<Piece>, soundFirst: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        for (i in 0 until maxOf(picture.size, sound.size)) {
            val tracks = listOfNotNull(sound.getOrNull(i)?.let { SOUND to it }, picture.getOrNull(i)?.let { PICTURE to it }).let { if (soundFirst) it else it.reversed() }
            // First with places that aren't right yet, to know how long the head gets.
            val length = head(i, tracks, 0).size
            out.write(head(i, tracks, length + 8))
            out.write(box("mdat", *tracks.map { it.second.data.encodeToByteArray() }.toTypedArray()))
        }
        return out.toByteArray()
    }

    private fun head(number: Int, tracks: List<Pair<Int, Piece>>, dataAt: Int): ByteArray {
        var at = dataAt
        return box("moof", box("mfhd", int(0), int(number)), *tracks.map { (track, piece) ->
            // The sound has two samples of 1024 per piece, the picture one of a tenth of a second.
            val sizes = piece.data.length.let { if (track == SOUND) listOf(it / 2, it - it / 2) else listOf(it) }
            val samples = sizes.map { int(if (track == SOUND) 1024 else 100_000) + int(it) }.reduce(ByteArray::plus)
            val first = if (track == SOUND) int(0x301) + int(sizes.size) + int(at) else int(0x305) + int(sizes.size) + int(at) + int(0)
            at += piece.data.length
            // Short times until they need more room, as Twitch has them.
            val time = if (piece.time shr 32 == 0L) box("tfdt", int(0), int(piece.time.toInt())) else box("tfdt", int(0x1000000), int((piece.time shr 32).toInt()), int(piece.time.toInt()))
            box("traf", box("tfhd", int(0x20000), int(track)), time, box("trun", first, samples))
        }.toTypedArray())
    }

    fun mp4(file: ByteArray): Read {
        val got = hashMapOf(SOUND to mutableListOf<Piece>(), PICTURE to mutableListOf())
        fun int(at: Int) = (0..3).fold(0) { v, i -> v shl 8 or (file[at + i].toInt() and 0xFF) }
        fun boxes(from: Int, end: Int): List<Triple<String, Int, Int>> = buildList {
            var at = from
            while (at < end) {
                check(int(at) in 8..end - at) { "box of ${int(at)} bytes at $at of $end" }
                add(Triple(String(file, at + 4, 4), at + 8, at + int(at)))
                at += int(at)
            }
        }
        for ((_, head, end) in boxes(0, file.size).filter { it.first == "moof" }) for ((_, from, to) in boxes(head, end).filter { it.first == "traf" }) {
            val parts = boxes(from, to).associate { it.first to it.second }
            val run = parts.getValue("trun")
            val each = run + if (int(run) and 4 != 0) 16 else 12
            val at = parts.getValue("tfdt")
            val time = if (int(at) == 0) int(at + 4).toLong() and 0xFFFFFFFFL else int(at + 4).toLong() shl 32 or (int(at + 8).toLong() and 0xFFFFFFFFL)
            val size = (0 until int(run + 4)).sumOf { int(each + it * 8 + 4) }
            got.getValue(int(parts.getValue("tfhd") + 4)) += Piece(time, String(file, head - 8 + int(run + 8), size))
        }
        return Read(got.getValue(PICTURE), got.getValue(SOUND))
    }

    private fun int(value: Int) = ByteArray(4) { (value ushr (24 - 8 * it)).toByte() }

    private fun box(type: String, vararg content: ByteArray): ByteArray {
        val all = content.fold(ByteArray(0), ByteArray::plus)
        return int(all.size + 8) + type.encodeToByteArray() + all
    }
}

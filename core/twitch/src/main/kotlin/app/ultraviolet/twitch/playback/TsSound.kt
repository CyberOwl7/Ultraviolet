package app.ultraviolet.twitch.playback

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.abs

/** The sound (AAC) of an MPEG-TS file: the packets that carry it. */
internal class TsSoundReader : SoundReader {
    private val packets = TsPackets()
    private val pieces = ArrayList<PartSound.Piece>()
    private var time = TsPackets.NO_TIME
    private val piece = ByteArrayOutputStream()

    override fun add(bytes: ByteArray, length: Int) = packets.add(bytes, length) { data, at ->
        if (packets.isSound(data, at)) {
            if (TsPackets.startsUnit(data, at)) {
                endPiece()
                time = TsPackets.unitTime(data, at)
            }
            if (time != TsPackets.NO_TIME) piece.write(data, at, TsPackets.SIZE)
        }
    }

    override fun sound(): PartSound? {
        endPiece()
        return if (pieces.isEmpty() || packets.broken) null else PartSound(pieces, packets.sound)
    }

    private fun endPiece() {
        if (piece.size() > 0) pieces += PartSound.Piece(time, piece.toByteArray())
        piece.reset()
    }
}

/** For MPEG-TS: the file's own packets with sound are left out, and [sound]'s put in under their ID. */
internal class TsSoundSwap(private val sound: PartSound) : SoundSwap {
    private val packets = TsPackets()
    private var next = 0
    private var counter = 0
    override var fits: Boolean? = null
        private set

    override fun add(bytes: ByteArray, length: Int, out: OutputStream) = packets.add(bytes, length, other = { b, at, n -> out.write(b, at, n) }) { data, at ->
        val time = if (packets.isSound(data, at) && TsPackets.startsUnit(data, at)) TsPackets.unitTime(data, at) else TsPackets.NO_TIME
        if (fits == null && time != TsPackets.NO_TIME) {
            fits = abs(TsPackets.ticks(sound.pieces.first().time, time)) <= FITS_TICKS
            counter = data[at + 3].toInt() and 0x0F
        }
        if (fits == true && packets.isSound(data, at)) {
            // In step with the file's own, so that sound and picture come in as they did.
            if (time != TsPackets.NO_TIME) write(out) { TsPackets.ticks(it.time, time) >= 0 }
        } else {
            out.write(data, at, TsPackets.SIZE)
        }
    }

    override fun finish(out: OutputStream) {
        if (fits == true) write(out) { true }
        packets.rest { b, at, n -> out.write(b, at, n) }
    }

    private fun write(out: OutputStream, due: (PartSound.Piece) -> Boolean) {
        while (next < sound.pieces.size && due(sound.pieces[next])) {
            val piece = sound.pieces[next++].bytes.copyOf()
            for (at in piece.indices step TsPackets.SIZE) {
                // The file's own ID for its sound, and the packets numbered on from its first one.
                piece[at + 1] = ((piece[at + 1].toInt() and 0xE0) or (packets.sound shr 8)).toByte()
                piece[at + 2] = packets.sound.toByte()
                piece[at + 3] = ((piece[at + 3].toInt() and 0xF0) or counter).toByte()
                if (piece[at + 3].toInt() and 0x10 != 0) counter = (counter + 1) and 0x0F
            }
            out.write(piece)
        }
    }

    private companion object {
        /** 0.1 s: a file of another moment is off by seconds, one cut alike by less than one piece of sound. */
        const val FITS_TICKS = 9_000L
    }
}

/** Cuts what is [add]ed into transport packets and finds out which of them are the AAC sound. */
internal class TsPackets {
    private val part = ByteArray(SIZE)
    private var partLength = 0
    private var tables = -1

    /** The sound's packet ID; -1 until the file has said. */
    var sound = -1
        private set
    /** What came isn't MPEG-TS (any more). */
    var broken = false
        private set

    /** Calls [packet] for every whole packet (the array, and where it starts), and [other] for what isn't MPEG-TS. */
    fun add(bytes: ByteArray, length: Int, other: (ByteArray, Int, Int) -> Unit = { _, _, _ -> }, packet: (ByteArray, Int) -> Unit) {
        var at = 0
        while (at < length) {
            if (broken) {
                other(bytes, at, length - at)
                return
            }
            if (partLength == 0 && length - at >= SIZE) {
                if (!read(bytes, at)) continue
                packet(bytes, at)
                at += SIZE
                continue
            }
            val n = minOf(SIZE - partLength, length - at)
            bytes.copyInto(part, partLength, at, at + n)
            partLength += n
            at += n
            if (partLength < SIZE) continue
            partLength = 0
            if (read(part, 0)) packet(part, 0) else other(part, 0, SIZE)
        }
    }

    /** What was added last and isn't a whole packet. */
    fun rest(other: (ByteArray, Int, Int) -> Unit) {
        if (partLength > 0) other(part, 0, partLength)
        partLength = 0
    }

    fun isSound(data: ByteArray, at: Int): Boolean = sound >= 0 && id(data, at) == sound

    private fun read(data: ByteArray, at: Int): Boolean {
        if (data[at] != SYNC) {
            broken = true
            return false
        }
        val id = id(data, at)
        if (id == 0) {
            val table = table(data, at, 0x00) ?: return true
            // Programs of 4 bytes after the 8 of the header; number 0 is about the network.
            for (i in table.first + 8..table.last - 3 step 4) if (u16(data, i) != 0) tables = u16(data, i + 2) and 0x1FFF
        } else if (id == tables) {
            val table = table(data, at, 0x02) ?: return true
            var i = table.first + 12 + (u16(data, table.first + 10) and 0x0FFF)
            var found = -1
            while (i + 4 <= table.last && found < 0) {
                if (data[i] == AAC) found = u16(data, i + 1) and 0x1FFF
                i += 5 + (u16(data, i + 3) and 0x0FFF)
            }
            sound = found
        }
        return true
    }

    /** Where the table of [type] is that this packet holds all of (without its checksum), or null. */
    private fun table(data: ByteArray, at: Int, type: Int): IntRange? {
        val start = payload(data, at)
        if (!startsUnit(data, at) || start >= at + SIZE) return null
        val table = start + 1 + (data[start].toInt() and 0xFF)
        if (table + 12 > at + SIZE || data[table].toInt() != type) return null
        val end = table + 3 + (u16(data, table + 1) and 0x0FFF) - 4
        return if (end <= at + SIZE) table until end else null
    }

    companion object {
        const val SIZE = 188
        const val NO_TIME = -1L
        private const val SYNC: Byte = 0x47
        private const val AAC: Byte = 0x0F
        /** Times are 33 bits long and start over after 26.5 hours. */
        private const val TIMES = 1L shl 33

        private fun u16(data: ByteArray, at: Int) = (data[at].toInt() and 0xFF shl 8) or (data[at + 1].toInt() and 0xFF)

        private fun id(data: ByteArray, at: Int) = u16(data, at + 1) and 0x1FFF

        /** Whether a new table, picture or piece of sound starts in this packet. */
        fun startsUnit(data: ByteArray, at: Int) = data[at + 1].toInt() and 0x40 != 0

        /** Where the packet's content starts; its end when it has none. */
        private fun payload(data: ByteArray, at: Int): Int {
            val flags = data[at + 3].toInt()
            return when {
                flags and 0x10 == 0 -> at + SIZE
                flags and 0x20 != 0 -> at + 5 + (data[at + 4].toInt() and 0xFF)
                else -> at + 4
            }
        }

        /** The time of the picture or piece of sound that starts in this packet, or [NO_TIME]. */
        fun unitTime(data: ByteArray, at: Int): Long {
            val p = payload(data, at)
            if (p + 14 > at + SIZE || data[p].toInt() != 0 || data[p + 1].toInt() != 0 || data[p + 2].toInt() != 1) return NO_TIME
            if (data[p + 7].toInt() and 0x80 == 0) return NO_TIME
            return (data[p + 9].toLong() and 0x0E shl 29) or ((u16(data, p + 10) ushr 1).toLong() shl 15) or (u16(data, p + 12) ushr 1).toLong()
        }

        /** From one time to another; below 0 when [to] is the earlier one. */
        fun ticks(from: Long, to: Long): Long {
            val ahead = (to - from) and (TIMES - 1)
            return if (ahead >= TIMES / 2) ahead - TIMES else ahead
        }
    }
}

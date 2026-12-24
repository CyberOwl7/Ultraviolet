package app.ultraviolet.twitch.playback

import java.io.OutputStream
import kotlin.math.abs

/** The sound (AAC) of a fragmented MP4 file: for each of its fragments (0.1 s) one with only the sound. */
internal class Mp4SoundReader : SoundReader {
    private val boxes = Mp4Boxes()
    private val pieces = ArrayList<PartSound.Piece>()
    private var track = -1
    private var broken = false

    /** The fragment being read: its head and then its sound, which starts [from] bytes into the file's own fragment. */
    private var piece = ByteArray(0)
    private var filled = 0
    private var from = 0L
    private var time = 0L

    override fun add(bytes: ByteArray, length: Int) = boxes.add(bytes, length, fragment = ::start) { data, at, n, position ->
        // The part of these bytes that is the fragment's sound.
        val left = piece.size - filled
        val skip = maxOf(0L, from - position)
        val got = minOf(n - skip, left.toLong()).toInt()
        if (left > 0 && got > 0) {
            data.copyInto(piece, filled, at + skip.toInt(), at + skip.toInt() + got)
            filled += got
            from += got
            if (filled == piece.size) pieces += PartSound.Piece(time, piece)
        }
    }

    private fun start(head: ByteArray) {
        if (filled < piece.size) broken = true
        val sound = Mp4Track.all(head).firstOrNull { it.isAac && (track < 0 || it.track == track) } ?: return
        track = sound.track
        time = sound.time
        from = sound.dataAt.toLong()
        piece = head.copyOf(head.size + Mp4Boxes.HEADER + sound.dataLength)
        sound.hideOthers(piece)
        // The sound comes right after this fragment's head, in a box of its own.
        Mp4Boxes.putInt(piece, sound.dataAtField, head.size + Mp4Boxes.HEADER)
        Mp4Boxes.putInt(piece, head.size, Mp4Boxes.HEADER + sound.dataLength)
        "mdat".encodeToByteArray().copyInto(piece, head.size + 4)
        filled = head.size + Mp4Boxes.HEADER
    }

    override fun sound(): PartSound? = if (broken || filled < piece.size || pieces.isEmpty()) null else PartSound(pieces, track)
}

/** For fragmented MP4: [sound]'s fragments go in between the file's own, whose sound is no longer listed. */
internal class Mp4SoundSwap(private val sound: PartSound) : SoundSwap {
    private val boxes = Mp4Boxes()
    private var next = 0
    override var fits: Boolean? = null
        private set

    override fun add(bytes: ByteArray, length: Int, out: OutputStream) = boxes.add(bytes, length, fragment = { head ->
        val own = Mp4Track.all(head).firstOrNull { it.isAac && it.track == sound.track }
        if (fits == null) fits = own != null && abs(own.time - sound.pieces.first().time) <= FITS_TICKS
        if (fits == true && own != null) {
            // In step with the file's own, so that sound and picture come in as they did.
            write(out) { it.time <= own.time }
            own.hide(head)
        }
        out.write(head)
    }) { data, at, n, _ -> out.write(data, at, n) }

    override fun finish(out: OutputStream) {
        if (fits == true) write(out) { true }
        boxes.rest { data, at, n -> out.write(data, at, n) }
    }

    private fun write(out: OutputStream, due: (PartSound.Piece) -> Boolean) {
        while (next < sound.pieces.size && due(sound.pieces[next])) out.write(sound.pieces[next++].bytes)
    }

    private companion object {
        /** 0.1 s of sound at 48 kHz, whose samples are what its times count. */
        const val FITS_TICKS = 4_800L
    }
}

/** One track's part of a fragment's head ("traf"), where it is in there and what it says about its data. */
private class Mp4Track(
    private val at: Int,
    val track: Int,
    /** When it starts, in the track's own units. */
    val time: Long,
    /** AAC has 1024 samples in a frame, always; Twitch gives pictures times in millionths of a second. */
    val isAac: Boolean,
    /** Where its data starts, counted from the fragment's start, and where the head says so. */
    val dataAt: Int,
    val dataAtField: Int,
    val dataLength: Int,
) {
    /** Takes the track out of [head] without moving anything: players skip a "free" box. */
    fun hide(head: ByteArray) {
        hide(head, at)
    }

    fun hideOthers(head: ByteArray) {
        for ((other) in children(head, Mp4Boxes.HEADER, head.size, "traf")) if (other != at) hide(head, other)
    }

    companion object {
        /** What one track has in a fragment of 0.1 s is far below this. */
        private const val LARGEST_DATA = 1 shl 25

        /** The tracks in a fragment's [head] ("moof"); one that is laid out in a way not used by Twitch is left out. */
        fun all(head: ByteArray): List<Mp4Track> = children(head, Mp4Boxes.HEADER, head.size, "traf").mapNotNull { (at, end) ->
            fun only(type: String, atLeast: Int) = children(head, at + Mp4Boxes.HEADER, end, type).singleOrNull()?.takeIf { (from, to) -> to - from >= atLeast }
            val (header) = only("tfhd", 16) ?: return@mapNotNull null
            val (start, startEnd) = only("tfdt", 16) ?: return@mapNotNull null
            val longTime = head[start + 8].toInt() != 0 && startEnd - start >= 20
            val (run, runEnd) = only("trun", 28) ?: return@mapNotNull null
            // Data counted from the file's start, or without the fields read here.
            val flags = Mp4Boxes.int(head, run + 8) and 0xFFFFFF
            if (Mp4Boxes.int(head, header + 8) and 0x1 != 0 || flags and 0x301 != 0x301) return@mapNotNull null
            val each = 4 * Integer.bitCount(flags and 0xF00)
            val first = run + if (flags and 0x4 != 0) 24 else 20
            val count = Mp4Boxes.int(head, run + 12)
            if (count < 1 || first + count.toLong() * each > runEnd) return@mapNotNull null
            val length = (0 until count).sumOf { Mp4Boxes.int(head, first + it * each + 4).toLong() and 0xFFFFFFFFL }
            if (length > LARGEST_DATA) return@mapNotNull null
            Mp4Track(
                at,
                track = Mp4Boxes.int(head, header + 12),
                time = if (longTime) Mp4Boxes.long(head, start + 12) else Mp4Boxes.int(head, start + 12).toLong() and 0xFFFFFFFFL,
                isAac = Mp4Boxes.int(head, first) == 1024,
                dataAt = Mp4Boxes.int(head, run + 16),
                dataAtField = run + 16,
                dataLength = length.toInt(),
            )
        }

        private fun hide(head: ByteArray, at: Int) {
            "free".encodeToByteArray().copyInto(head, at + 4)
        }

        /** The boxes of [type] between [from] and [end]: where each starts and ends. */
        private fun children(head: ByteArray, from: Int, end: Int, type: String): List<Pair<Int, Int>> = buildList {
            var at = from
            while (at + Mp4Boxes.HEADER <= end) {
                val size = Mp4Boxes.int(head, at)
                if (size < Mp4Boxes.HEADER || size > end - at) break
                if (String(head, at + 4, 4, Charsets.ISO_8859_1) == type) add(at to at + size)
                at += size
            }
        }
    }
}

/** Cuts what is [add]ed into the boxes an MP4 file is made of; the heads of its fragments ("moof") come whole. */
internal class Mp4Boxes {
    private var held = ByteArray(HEADER)
    private var heldLength = 0
    /** Of the box being passed on. */
    private var left = 0L
    /** Bytes since the start of the last fragment's head. */
    private var position = 0L

    /**
     * Calls [fragment] with every fragment's head, and [other] with everything else as it comes: the array, where in it, how
     * many bytes, and how far that is from the start of the last fragment.
     */
    fun add(bytes: ByteArray, length: Int, fragment: (ByteArray) -> Unit, other: (ByteArray, Int, Int, Long) -> Unit) {
        var at = 0
        while (at < length) {
            if (left > 0) {
                val n = minOf(left, (length - at).toLong()).toInt()
                other(bytes, at, n, position)
                position += n
                left -= n
                at += n
                continue
            }
            val n = minOf(held.size - heldLength, length - at)
            bytes.copyInto(held, heldLength, at, at + n)
            heldLength += n
            at += n
            if (heldLength < held.size) continue
            val size = int(held, 0)
            if (int(held, 4) == MOOF && size in HEADER + 1..LARGEST_HEAD) {
                if (held.size < size) {
                    held = held.copyOf(size)
                    continue
                }
                fragment(held)
                position = size.toLong()
            } else {
                other(held, 0, HEADER, position)
                position += HEADER
                // Sizes of 64 bits or "up to the end" don't come up; a wrong one means that this isn't MP4: all passed on.
                left = if (size >= HEADER) (size - HEADER).toLong() else Long.MAX_VALUE
            }
            held = ByteArray(HEADER)
            heldLength = 0
        }
    }

    /** What was added last and isn't a whole head. */
    fun rest(other: (ByteArray, Int, Int) -> Unit) {
        if (heldLength > 0) other(held, 0, heldLength)
        heldLength = 0
    }

    companion object {
        const val HEADER = 8
        private const val MOOF = 0x6D6F6F66
        private const val LARGEST_HEAD = 1 shl 20

        fun int(data: ByteArray, at: Int): Int =
            (data[at].toInt() and 0xFF shl 24) or (data[at + 1].toInt() and 0xFF shl 16) or (data[at + 2].toInt() and 0xFF shl 8) or (data[at + 3].toInt() and 0xFF)

        fun long(data: ByteArray, at: Int): Long = (int(data, at).toLong() shl 32) or (int(data, at + 4).toLong() and 0xFFFFFFFFL)

        fun putInt(data: ByteArray, at: Int, value: Int) {
            for (i in 0..3) data[at + i] = (value ushr (24 - 8 * i)).toByte()
        }
    }
}

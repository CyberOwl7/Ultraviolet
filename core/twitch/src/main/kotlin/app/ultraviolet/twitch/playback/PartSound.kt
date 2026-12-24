package app.ultraviolet.twitch.playback

import java.io.OutputStream

/**
 * The sound of one file of a video, still packed as the file had it: [Piece]s of a tenth of a second or so, each with its
 * time. Twitch cuts all qualities of a stream at the same moments and gives them the same times, so the sound of one goes
 * with the picture of another ([swap]).
 */
class PartSound internal constructor(internal val pieces: List<Piece>, /** The sound's number in its file. */ internal val track: Int) {
    internal class Piece(/** When it starts, in the file's own units. */ val time: Long, val bytes: ByteArray)

    companion object {
        /** For a file of this [extension]: "ts" or "mp4", the two kinds Twitch has. */
        fun reader(extension: String): SoundReader = if (extension == "ts") TsSoundReader() else Mp4SoundReader()

        /** Puts [sound] into a file of the same [extension]. */
        fun swap(extension: String, sound: PartSound): SoundSwap = if (extension == "ts") TsSoundSwap(sound) else Mp4SoundSwap(sound)
    }
}

/** Takes the sound out of a file that comes a stretch at a time ([add]), and lets go of the rest. */
interface SoundReader {
    /** The next [length] bytes of the file, at the start of [bytes]. */
    fun add(bytes: ByteArray, length: Int)

    /** The sound of all that was added; null when none was found. */
    fun sound(): PartSound?
}

/**
 * Puts another sound into a file in place of its own, while the file is being read: [add] what has come, then [finish]. The
 * picture stays as it is. A file that the sound doesn't go with (it starts at another time, or is packed in a way not known
 * here) goes through unchanged.
 */
interface SoundSwap {
    /** Whether the sound goes with the file; null until the file's own sound starts. */
    val fits: Boolean?

    /** The next [length] bytes of the file, at the start of [bytes]; what is ready goes to [out]. */
    fun add(bytes: ByteArray, length: Int, out: OutputStream)

    /** The file has ended. */
    fun finish(out: OutputStream)
}

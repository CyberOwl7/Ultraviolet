package app.ultraviolet.twitch.playback

import java.net.URI

/**
 * A stretch (10 s) of a past video that Twitch muted for the music in it. The video's playlist names a file with silence
 * for it, [number]-muted.ts (or .mp4), in the folder each [quality] has. The file with the sound was [number].ts; it is
 * deleted within a day or so, and until then comes from what Twitch's servers around the world still remember of it. For
 * some channels a spare, [number]-unmuted.ts, stays for weeks. What was measured: docs/muted-videos.md.
 */
data class MutedPart(val video: String, val quality: String, val number: String, val extension: String, val query: String = "") {
    /** The part's file with silence, which is always there. */
    val silent: String get() = url(quality, "-muted")

    fun url(source: SoundSource): String = url(source.quality ?: quality, source.suffix)

    private fun url(quality: String, suffix: String) = "$video/$quality/$number$suffix.$extension$query"

    companion object {
        /** The video's own playlist (index-dvr.m3u8) lists the spares' names, whether or not they are there. */
        private val NAME = Regex("(https?://.+)/([\\w-]+)/(\\d+)-(?:un)?muted\\.(ts|mp4)(\\?.*)?")

        /** The part that the file at [url] is, or null when that isn't a muted one. */
        fun of(url: String): MutedPart? {
            if ("muted." !in url) return null
            val (video, quality, number, extension, query) = NAME.matchEntire(url)?.destructured ?: return null
            return MutedPart(video, quality, number, extension, query)
        }

        /** The muted parts in the media [playlist] of a video, which came from [url], and when they are on (ms into the video). */
        fun listed(playlist: String, url: String): List<Pair<LongRange, MutedPart>> {
            if ("muted." !in playlist) return emptyList()
            val base = URI(url)
            val parts = ArrayList<Pair<LongRange, MutedPart>>()
            var at = 0.0
            var length = 0.0
            for (line in playlist.lineSequence()) when {
                line.startsWith("#EXTINF:") -> length = line.substring(8).substringBefore(',').toDoubleOrNull() ?: 0.0
                line.isBlank() || line.startsWith("#") -> Unit
                else -> {
                    val end = at + length
                    if ("muted." in line) of(base.resolve(line.trim()).toString())?.let { parts += (at * 1000).toLong()..<(end * 1000).toLong() to it }
                    at = end
                }
            }
            return parts
        }
    }
}

/**
 * Where the sound of a muted part may still be: the part's file from before it was muted, or its spare, in the quality that
 * plays ([quality] null: played as it is) or in another one, whose sound then goes into the silent file ([PartSound]).
 */
data class SoundSource(
    val quality: String?,
    val suffix: String,
    val asked: Asked,
    /** Megabytes for 10 s of sound: not over mobile data. */
    val large: Boolean = false,
) {
    /**
     * With which headers. Twitch's servers remember a file separately for each kind of asker, and what nobody of that kind
     * watched there isn't remembered. The website's viewers are the most; its embedded player gets nothing at all.
     */
    enum class Asked(val headers: Map<String, String>) {
        Website(mapOf("Accept-Encoding" to "gzip, deflate, br", "Origin" to "https://www.twitch.tv")),
        Browser(mapOf("Accept-Encoding" to "gzip, deflate, br")),
        App(mapOf("Accept-Encoding" to "identity")),
    }

    override fun toString() = "${quality ?: "its own quality"}, ${if (suffix.isEmpty()) "original" else "spare"}, as ${asked.name.lowercase()}"

    companion object {
        /**
         * In the order they are asked for: what needs nothing put together first, then the smallest files. All from 480p up
         * have the same sound; 360p and 160p have a poorer one.
         */
        val ALL: List<SoundSource> = listOf(
            SoundSource(null, "", Asked.Website),
            SoundSource(null, "-unmuted", Asked.Website),
            SoundSource(null, "", Asked.Browser),
            SoundSource(null, "", Asked.App),
            SoundSource("audio_only", "-unmuted", Asked.Website),
            SoundSource("audio_only", "", Asked.App),
            SoundSource("audio_only", "", Asked.Browser),
            SoundSource("480p30", "", Asked.Website),
            SoundSource("480p30", "", Asked.Browser),
            SoundSource("720p60", "", Asked.Website, large = true),
            SoundSource("1080p60", "", Asked.Website, large = true),
            SoundSource("1080p60", "", Asked.App, large = true),
            SoundSource("chunked", "", Asked.Website, large = true),
            SoundSource("chunked", "", Asked.Browser, large = true),
        )
    }
}

/**
 * What is known about the sound of muted parts ([MutedPart]): which files are gone, so that they aren't asked for again at
 * every part and every time one plays, and which parts were played in silence. Used by several loading threads.
 */
class MutedSound {
    private class Video {
        val misses = HashMap<SoundSource, Int>()
        val found = HashSet<SoundSource>()
        val gone = HashSet<Pair<MutedPart, SoundSource>>()
        /** What a part was last loaded with; null: silence. */
        val loaded = HashMap<MutedPart, SoundSource?>()
        var slow = false
    }

    private val videos = object : LinkedHashMap<String, Video>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Video>) = size > VIDEOS_KEPT
    }

    /**
     * Where to ask for the sound of [part], likeliest and smallest first. Without what is known to be gone, and what this
     * video never had for its other parts ([GIVE_UP_AFTER] times) is only asked for now and then: Twitch deletes in stretches,
     * so a later one may still have it. [resumed]: the beginning of the part has been loaded, and the rest has to be from the
     * same file, as the files differ in length.
     */
    @Synchronized
    fun sources(part: MutedPart, large: Boolean, resumed: Boolean = false): List<SoundSource> {
        val video = videos.getOrPut(part.video) { Video() }
        if (resumed && part in video.loaded) return listOfNotNull(video.loaded[part])
        return SoundSource.ALL.filter { source ->
            source.quality != part.quality && (!source.large || (large && !video.slow)) && part to source !in video.gone &&
                (source in video.found || video.misses.getOrDefault(source, 0) < GIVE_UP_AFTER || part.number.last() == '0')
        }
    }

    /** Twitch has no such file (any more). */
    @Synchronized
    fun gone(part: MutedPart, source: SoundSource) {
        val video = videos[part.video] ?: return
        video.misses.merge(source, 1, Int::plus)
        video.gone += part to source
    }

    /** The large files take too long to get here for this video to go on meanwhile. */
    @Synchronized
    fun tooSlow(part: MutedPart) {
        videos[part.video]?.slow = true
    }

    /** What [part] plays with: the sound from [source], or none (null). */
    @Synchronized
    fun plays(part: MutedPart, source: SoundSource?) {
        val video = videos.getOrPut(part.video) { Video() }
        video.loaded[part] = source
        if (source != null) video.found += source
    }

    /** Whether [part] was last loaded without sound. */
    @Synchronized
    fun isSilent(part: MutedPart): Boolean = videos[part.video]?.loaded?.let { part in it && it[part] == null } == true

    private companion object {
        const val VIDEOS_KEPT = 4
        const val GIVE_UP_AFTER = 4
    }
}

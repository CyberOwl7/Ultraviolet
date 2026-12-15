package app.ultraviolet.twitch.playback

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One quality in a master playlist. [name] is Twitch's label, e.g. "1080p60", "720p30", "audio_only"; [codecs] is
 * the playlist's CODECS attribute (e.g. "avc1.64002A,mp4a.40.2"), empty when it has none.
 */
data class Variant(val uri: String, val name: String, val height: Int, val bandwidth: Long, val codecs: String = "") {
    val audioOnly: Boolean get() = name.equals("audio_only", ignoreCase = true) || (height == 0 && name.contains("audio", true))
    val videoCodec: VideoCodec get() = VideoCodec.of(codecs)
}

/** The video codec of a quality, from an HLS CODECS string (or a player format's codecs). */
enum class VideoCodec(val label: String) {
    H264("H.264"),
    H265("H.265"),
    AV1("AV1"),
    /** No video codec named (no CODECS attribute, audio only, or one this app doesn't know). */
    Unknown(""),
    ;

    /** The same encoding, as far as is known: an unnamed codec matches any (playlists without CODECS). */
    fun matches(other: VideoCodec): Boolean = this == other || this == Unknown || other == Unknown

    companion object {
        fun of(codecs: String?): VideoCodec {
            for (part in codecs.orEmpty().split(',')) {
                val c = part.trim().lowercase()
                when {
                    c.startsWith("avc1") || c.startsWith("avc3") -> return H264
                    c.startsWith("hvc1") || c.startsWith("hev1") -> return H265
                    c.startsWith("av01") -> return AV1
                }
            }
            return Unknown
        }
    }
}

object MasterPlaylist {

    fun parse(text: String, baseUrl: String? = null): List<Variant> {
        val base = baseUrl?.toHttpUrlOrNull()
        val out = mutableListOf<Variant>()
        var pending: Map<String, String>? = null
        val names = mutableMapOf<String, String>() // GROUP-ID -> NAME from #EXT-X-MEDIA
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val a = hlsAttributes(line)
                    val group = a["GROUP-ID"]
                    val name = a["NAME"]
                    if (group != null && name != null) names[group] = name
                }
                line.startsWith("#EXT-X-STREAM-INF:") -> pending = hlsAttributes(line)
                line.isNotEmpty() && !line.startsWith("#") && pending != null -> {
                    val a = pending
                    val height = a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0
                    val name = a["VIDEO"]?.let { names[it] ?: it } ?: if (height > 0) "${height}p" else "audio_only"
                    val uri = base?.resolve(line)?.toString() ?: line
                    out += Variant(uri, name.substringBefore(" ("), height, a["BANDWIDTH"]?.toLongOrNull() ?: 0, a["CODECS"].orEmpty())
                    pending = null
                }
            }
        }
        return out
    }

    /**
     * The variant closest to [target]: same name (and codec, if one has it) if there is one, else the highest that
     * isn't taller, in [target]'s codec where the copy has that (the phone plays it, and a splice stays one codec).
     */
    fun closest(variants: List<Variant>, target: Variant?): Variant? {
        if (variants.isEmpty()) return null
        if (target == null) return variants.filterNot { it.audioOnly }.maxByOrNull { it.height } ?: variants.first()
        val sameName = variants.filter { it.name == target.name }
        (sameName.firstOrNull { it.videoCodec == target.videoCodec } ?: sameName.firstOrNull { it.videoCodec.matches(target.videoCodec) })
            ?.let { return it }
        if (target.audioOnly) return variants.firstOrNull { it.audioOnly } ?: variants.minByOrNull { it.bandwidth }
        val video = variants.filterNot { it.audioOnly }
            .let { all -> all.filter { it.videoCodec.matches(target.videoCodec) }.ifEmpty { all } }
        return video.filter { it.height <= target.height }.maxByOrNull { it.height } ?: video.minByOrNull { it.height }
    }

    /**
     * Whether [a] and [b] are the same rendition of a stream (same quality name, " (source)" aside, height and video
     * codec, where both name one): then their segments are the same encoding, and one copy's can stand in for the other's without a splice
     * the decoder hears (a different rendition is another encoder: other timestamps, other sound, a format change).
     */
    fun sameRendition(a: Variant?, b: Variant?): Boolean =
        a != null && b != null && a.height == b.height && renditionName(a.name) == renditionName(b.name) &&
            a.videoCodec.matches(b.videoCodec)

    private fun renditionName(name: String): String = name.lowercase().removeSuffix("(source)").trim()

}

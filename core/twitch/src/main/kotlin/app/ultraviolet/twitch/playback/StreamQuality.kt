package app.ultraviolet.twitch.playback

/**
 * A default quality, chosen separately for Wi-Fi (unmetered) and mobile data (metered). [height] is the video
 * height it stands for (null: no fixed height).
 */
enum class QualityPreference(val height: Int?) {
    /** The player picks by the connection's speed. */
    Auto(null),
    /** Always the best (Twitch's "source"). */
    Source(null),
    P1080(1080),
    P720(720),
    P480(480),
    P360(360),
    P160(160),
    /** Only Twitch's audio rendition is loaded. */
    AudioOnly(null),
    ;

    /** How the player's track selection should be limited for this preference (see [QualityLimits]). */
    val limits: QualityLimits
        get() = when (this) {
            Auto -> QualityLimits()
            Source -> QualityLimits(highest = true)
            AudioOnly -> QualityLimits(audioOnly = true)
            // That height and nothing above it; the player may still go lower if the connection can't hold it.
            else -> QualityLimits(maxHeight = height)
        }

    companion object {
        val WIFI_DEFAULT = Auto
        /** Mobile data: 480p by default, which is about 1.5 GB less per hour than source at 1080p60. */
        val MOBILE_DEFAULT = P480

        fun forNetwork(metered: Boolean, wifi: QualityPreference, mobile: QualityPreference): QualityPreference =
            if (metered) mobile else wifi

        fun fromName(name: String?, fallback: QualityPreference): QualityPreference =
            entries.firstOrNull { it.name == name } ?: fallback
    }
}

/**
 * Limits on the video quality: [maxHeight] (null = none), [highest] = always the best variant, [audioOnly] = only
 * the audio rendition (a master playlist restriction, so it needs a reload; the others apply without one).
 */
data class QualityLimits(
    val maxHeight: Int? = null,
    val highest: Boolean = false,
    val audioOnly: Boolean = false,
    /** The data saver's cap on the video's bitrate (bit/s; null = none); wins over [highest]. */
    val maxBitrate: Int? = null,
) {
    /** The tighter of this and another height cap (e.g. multi-view's 720p for small tiles). */
    fun cappedAt(otherMaxHeight: Int?): QualityLimits = when {
        otherMaxHeight == null -> this
        maxHeight == null -> copy(maxHeight = otherMaxHeight, highest = false)
        else -> copy(maxHeight = minOf(maxHeight, otherMaxHeight))
    }

    /**
     * The variant these limits lead to when the connection is fast enough: what the player would pick from
     * [variants] (also what the quality label shows before playback says otherwise). Falls back to the lowest
     * video variant when everything is above [maxHeight].
     */
    fun bestVariant(variants: List<Variant>): Variant? {
        if (audioOnly) return variants.firstOrNull { it.audioOnly }
        val video = variants.filterNot { it.audioOnly }
        val allowed = maxHeight?.let { cap -> video.filter { it.height <= cap } }?.ifEmpty { null }
            ?: if (maxHeight != null) listOfNotNull(video.minByOrNull { it.height }) else video
        return allowed.maxWithOrNull(compareBy<Variant> { it.height }.thenBy { it.bandwidth })
    }
}

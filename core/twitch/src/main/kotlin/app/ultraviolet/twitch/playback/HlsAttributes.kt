package app.ultraviolet.twitch.playback

private val HLS_ATTRIBUTE = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

/** The `KEY=value` attributes of an HLS tag line (after its `:`), with quoted values unquoted. */
internal fun hlsAttributes(line: String): Map<String, String> =
    HLS_ATTRIBUTE.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }

private val EXTINF = Regex("""(?m)^#EXTINF:([0-9.]+)""")

/** The lengths of a media playlist's segments, in seconds. */
internal fun segmentSeconds(mediaPlaylist: String): Sequence<Double> =
    EXTINF.findAll(mediaPlaylist).mapNotNull { it.groupValues[1].toDoubleOrNull() }

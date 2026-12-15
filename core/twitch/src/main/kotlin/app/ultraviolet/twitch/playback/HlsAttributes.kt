package app.ultraviolet.twitch.playback

private val HLS_ATTRIBUTE = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

/** The `KEY=value` attributes of an HLS tag line (after its `:`), with quoted values unquoted. */
internal fun hlsAttributes(line: String): Map<String, String> =
    HLS_ATTRIBUTE.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }

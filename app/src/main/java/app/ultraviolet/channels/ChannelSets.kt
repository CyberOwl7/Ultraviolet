package app.ultraviolet.channels

// Channels kept in a DataStore as a set of "id:login" (muted channels, the watch streak and notification lists).

/** Channel ID -> login. */
internal fun Set<String>?.channelLogins(): Map<String, String> =
    orEmpty().filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':') }

/** The set with [channelId] put on it ([on], replacing an entry with an older [login]) or taken off. */
internal fun Set<String>?.withChannel(channelId: String, login: String, on: Boolean): Set<String> {
    val others = orEmpty().filterNot { it.substringBefore(':') == channelId }.toSet()
    return if (on) others + "$channelId:$login" else others
}

package app.ultraviolet.twitch.events

/** [url] if it is a web address the app may load or open: https only, so no other app is started with it. */
internal fun https(url: String): String? = url.trim().takeIf { it.startsWith("https://") && it.length in 10..2048 && it.none { c -> c.isWhitespace() || c.isISOControl() } }

private val HEX = Regex("#?([0-9a-fA-F]{6})")

/** A colour as `#RRGGBB`, or null when [text] is none. */
internal fun color(text: String?): String? = text?.trim()?.let { HEX.matchEntire(it) }?.let { "#" + it.groupValues[1].uppercase() }

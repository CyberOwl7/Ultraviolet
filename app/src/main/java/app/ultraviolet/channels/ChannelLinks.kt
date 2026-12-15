package app.ultraviolet.channels

/**
 * Twitch's page of channel [login]: the desktop site, or the mobile one ([mobile]). "Open in browser" uses [mobile]: opened at www, Twitch redirects a phone to m.twitch.tv,
 * and the browser hands that redirect to this app when it may open twitch.tv links, so the stream opened here instead.
 */
fun twitchChannelUrl(login: String, mobile: Boolean = false): String =
    (if (mobile) "https://m.twitch.tv/" else "https://www.twitch.tv/") + login

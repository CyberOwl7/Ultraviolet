package app.ultraviolet.notify

import app.ultraviolet.twitch.helix.Stream

/**
 * Which newly live channels get a go-live notification, after Settings › Notifications' advanced rules: the bell
 * (muted), Mute (hidden), favorites only, skipped categories, the repeat cooldown and quiet hours (favorites may
 * break through "No notifications"). Pure, so it is unit-tested without Android.
 */
object GoLiveFilter {
    /** [show]: announce now, [favorites] among them get the favorites' Android channel. */
    data class Pick(val show: List<Stream>, val favorites: Set<String>)

    fun pick(
        newlyLive: List<Stream>,
        prefs: NotifyPrefs,
        hidden: Set<String>,
        quiet: Boolean,
        lastNotified: Map<String, Long>,
        nowMillis: Long,
    ): Pick {
        val skip = prefs.skipCategoryList
        val cooldownMillis = prefs.cooldownMinutes * 60_000L
        val show = newlyLive.filter { s ->
            val favorite = s.userId in prefs.favorites
            s.userId !in prefs.muted && s.userId !in hidden &&
                (prefs.scope == NotifyScope.All || favorite) &&
                skip.none { it.equals(s.gameName, ignoreCase = true) } &&
                (cooldownMillis == 0L || lastNotified[s.userId]?.let { nowMillis - it >= cooldownMillis } ?: true) &&
                (!quiet || (favorite && prefs.favoritesBreakQuiet))
        }
        return Pick(show, show.map { it.userId }.filter { it in prefs.favorites }.toSet())
    }
}

package app.ultraviolet.ui.common

/** Sorts the twitch.tv links Android hands to the app into ones it shows and ones that belong in a browser. */
object TwitchLinks {
    val HOSTS = setOf("www.twitch.tv", "twitch.tv", "m.twitch.tv")

    /** Whether [host] is twitch.tv or one of its subdomains. */
    fun isTwitchHost(host: String?): Boolean = host?.lowercase()?.let { it == "twitch.tv" || it.endsWith(".twitch.tv") } == true

    /**
     * twitch.tv pages that aren't channels. The app can't show them, and its channel link (twitch.tv/<name>) would
     * otherwise read e.g. twitch.tv/activate as a channel called "activate". Login and device approval pages are
     * the ones that matter: they reach the app while the user approves a login in a browser.
     */
    private val WEB_ONLY = setOf(
        "activate", "login", "signup", "logout", "passport-callback", "user", "settings", "subscriptions",
        "inventory", "drops", "wallet", "payments", "prime", "turbo", "bits", "store", "search", "directory",
        "videos", "following", "friends", "messages", "downloads", "jobs", "p", "broadcast", "creatorcamp",
    )

    /** True for a twitch.tv page (not a channel) that should open in the browser instead of the app. */
    fun isWebOnly(scheme: String?, host: String?, path: String?): Boolean {
        if (scheme?.lowercase() != "https" || host?.lowercase() !in HOSTS) return false
        val first = path.orEmpty().split('/').firstOrNull { it.isNotEmpty() } ?: return false
        return first.lowercase() in WEB_ONLY
    }
}

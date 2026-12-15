package app.ultraviolet.twitch.auth

/** Supplies the current user access token to API clients. Implemented by the app's session store. */
interface TokenProvider {
    /** A token that should still be valid, refreshed ahead of expiry when needed. Null when logged out. */
    suspend fun accessToken(): String?

    /** Called after Twitch rejected [rejected] with 401: refresh it and return the new token, or null if that failed. */
    suspend fun refreshAfterRejection(rejected: String): String?
}

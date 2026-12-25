package app.ultraviolet.twitch.gql

/**
 * Which signed-in GQL mutations go out with the Android TV login first (Twitch's first-party Android TV client and
 * a token issued to it by the device-code flow). Twitch's TV app can't run the website's integrity script, so its
 * client is not asked for an integrity token; with its token, follows, bonus claims, redeems, cheers, drop claims
 * and the like may work without Twitch's own page. Unverified against Twitch: when it refuses, the request goes out
 * as before (website client, web login, integrity token), so nothing is lost by trying.
 */
object TvGqlRouting {
    /** Twitch's Android TV app's public client ID (device-code flow, no secret). */
    const val ANDROID_TV_CLIENT_ID = "ue6666qo983tsx6so1t0vnawi233wa"

    /** Markers of the mutations that Twitch asks an integrity token for (operation names or fields in the body). */
    private val MUTATIONS = listOf(
        "followUser(", "unfollowUser(", "ClaimCommunityPoints", "RedeemCustomReward", "sendCheer(",
        "ClaimDropRewards", "SendGigantifiedChatEmote", "ShareViewerMilestone",
        "makePrediction(", "voteInPoll(", "contributeCommunityPointsCommunityGoal(", "useChatNotificationToken(", "joinRaid(", "leaveRaid(",
    )

    /** Whether a GQL request body (JSON text) is one of those mutations. */
    fun routes(body: String): Boolean = MUTATIONS.any { it in body }

    /** Whether Twitch's answer to the TV-login attempt is a refusal, so the request should go out the usual way. */
    fun refused(status: Int, body: String): Boolean {
        if (status == 401 || status == 403 || status >= 500) return true
        val text = body.lowercase()
        return "integrity" in text || "unauthorized" in text || "unauthenticated" in text || "forbidden" in text ||
            "invalid oauth" in text || "\"service error\"" in text
    }
}

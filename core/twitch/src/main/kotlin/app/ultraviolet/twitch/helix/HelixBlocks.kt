package app.ultraviolet.twitch.helix

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Blocking users (the viewer's own block list). Scopes user:read:blocked_users / user:manage:blocked_users, both
// requested at login. Blocking hides the user's messages and whispers on Twitch for this account.

@Serializable
data class BlockedUser(
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val login: String = "",
    @SerialName("display_name") val displayName: String = "",
)

/** The users [userId] blocked (every page, up to [max]). `GET /users/blocks`. */
suspend fun HelixClient.getBlockedUsers(userId: String, max: Int = 2_000): List<BlockedUser> =
    allPages(max) { cursor ->
        get<HelixPage<BlockedUser>>("users/blocks") {
            addQueryParameter("broadcaster_id", userId)
            addQueryParameter("first", "100")
            cursor?.let { addQueryParameter("after", it) }
        }
    }

/** Blocks [targetUserId] for the logged-in user. `PUT /users/blocks`. */
suspend fun HelixClient.blockUser(targetUserId: String) {
    sendRaw("PUT", "users/blocks", EMPTY_REQUEST) {
        addQueryParameter("target_user_id", targetUserId)
        addQueryParameter("source_context", "chat")
    }
}

/** `DELETE /users/blocks`. */
suspend fun HelixClient.unblockUser(targetUserId: String) {
    sendRaw("DELETE", "users/blocks", null) { addQueryParameter("target_user_id", targetUserId) }
}

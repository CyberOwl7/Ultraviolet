package app.ultraviolet.twitch.helix

/**
 * Sets [userId]'s name colour in chat: one of Twitch's named colours ("blue_violet"), or "#RRGGBB" for Turbo and
 * Prime accounts. `PUT /chat/color`, scope user:manage:chat_color (asked for at login since chat identity, not
 * required: [app.ultraviolet.twitch.auth.Scopes.chatColor]).
 */
suspend fun HelixClient.updateUserChatColor(userId: String, color: String) {
    sendRaw("PUT", "chat/color", EMPTY_REQUEST) {
        addQueryParameter("user_id", userId)
        addQueryParameter("color", color)
    }
}

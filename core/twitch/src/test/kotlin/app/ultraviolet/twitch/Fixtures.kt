package app.ultraviolet.twitch

import app.ultraviolet.twitch.auth.TokenProvider

object Fixtures {
    fun chatMessageFrame(
        channelId: String = "1971641",
        userId: String = "2914196",
        text: String = "Hi chat Kappa @someone",
    ) = """
        {"metadata":{"message_id":"m-1","message_type":"notification","message_timestamp":"2026-11-23T10:11:12.4Z",
          "subscription_type":"channel.chat.message","subscription_version":"1"},
         "payload":{"subscription":{"id":"sub-1","status":"enabled","type":"channel.chat.message","version":"1",
            "condition":{"broadcaster_user_id":"$channelId","user_id":"$userId"},
            "transport":{"method":"websocket","session_id":"s-1"},"created_at":"2026-11-23T10:11:12Z","cost":0},
          "event":{"broadcaster_user_id":"$channelId","broadcaster_user_login":"streamer","broadcaster_user_name":"Streamer",
            "chatter_user_id":"4145994","chatter_user_login":"viewer32","chatter_user_name":"Viewer32",
            "message_id":"cc106a89","message":{"text":"$text","fragments":[
              {"type":"text","text":"Hi chat ","cheermote":null,"emote":null,"mention":null},
              {"type":"emote","text":"Kappa","cheermote":null,"emote":{"id":"25","emote_set_id":"0","owner_id":"0","format":["static"]},"mention":null},
              {"type":"text","text":" ","cheermote":null,"emote":null,"mention":null},
              {"type":"mention","text":"@someone","cheermote":null,"emote":null,"mention":{"user_id":"99","user_name":"Someone","user_login":"someone"}}]},
            "color":"#00FF7F","badges":[{"set_id":"moderator","id":"1","info":""}],"message_type":"text",
            "cheer":null,"reply":null,"channel_points_custom_reward_id":null,"source_broadcaster_user_id":null}}}
    """.trimIndent()

    fun welcome(sessionId: String = "s-1", keepalive: Int = 10) =
        """{"metadata":{"message_id":"w","message_type":"session_welcome","message_timestamp":"2026-11-23T10:00:00Z"},
           "payload":{"session":{"id":"$sessionId","status":"connected","connected_at":"2026-11-23T10:00:00Z",
           "keepalive_timeout_seconds":$keepalive,"reconnect_url":null}}}"""

    fun keepalive() =
        """{"metadata":{"message_id":"k","message_type":"session_keepalive","message_timestamp":"2026-11-23T10:00:05Z"},"payload":{}}"""

    fun subscriptionCreated(type: String) =
        """{"data":[{"id":"id-$type","status":"enabled","type":"$type","version":"1","condition":{}}],"total":1}"""

    class FakeTokens(var token: String = "token-1", private val refreshed: String? = "token-2") : TokenProvider {
        var refreshCalls = 0
        override suspend fun accessToken() = token
        override suspend fun refreshAfterRejection(rejected: String): String? {
            refreshCalls++
            return refreshed?.also { token = it }
        }
    }
}

package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonObject

/**
 * One user's record in a channel as Twitch keeps it for the channel's moderators (what twitch.tv's own user card shows):
 * their messages with those deleted, what AutoMod held, and what moderators did about them, newest first.
 * [next]: where the next page starts (null: that was all). [comments]: what moderators wrote about the user, newest first.
 */
data class ModUserLogs(val entries: List<Entry>, val count: Int?, val next: String?, val comments: List<Comment>) {
    /** With the page after it; an entry that moved over between two reads is there once. */
    operator fun plus(page: ModUserLogs) = copy(
        entries = (entries + page.entries).distinctBy { it.id },
        next = page.next,
    )

    sealed interface Entry {
        val id: String
        /** RFC 3339. */
        val at: String
    }

    data class Message(override val id: String, override val at: String, val text: String, val deleted: Boolean) : Entry
    /** AutoMod caught it; [status]: PENDING, ALLOWED, DENIED or EXPIRED; [by]: who decided. */
    data class Held(override val id: String, override val at: String, val text: String, val category: String, val status: String, val by: String?) : Entry
    /** A ban, timeout, warning, ..., in Twitch's words (English). */
    data class Action(override val id: String, override val at: String, val text: String) : Entry

    data class Comment(val id: String, val at: String, val author: String, val text: String)

    companion object {
        const val PAGE = 50

        /**
         * Its fields were checked one by one against Twitch's schema, signed out (Dec 2026): Twitch then answers
         * "unauthenticated", so what comes back with a login hasn't been seen yet.
         */
        internal val QUERY = """
            query ModUserLogs(${'$'}channelID: ID!, ${'$'}targetID: ID!, ${'$'}after: Cursor) {
              viewerCardModLogs(channelID: ${'$'}channelID, targetID: ${'$'}targetID) {
                messages(first: $PAGE, after: ${'$'}after) {
                  ... on ViewerCardModLogsMessagesError { code }
                  ... on ViewerCardModLogsMessagesConnection {
                    count
                    pageInfo { hasNextPage }
                    edges {
                      cursor
                      node {
                        __typename
                        ... on ViewerCardModLogsChatMessage { id sentAt isDeleted content { text } }
                        ... on ViewerCardModLogsCaughtMessage { id sentAt category status resolver { login displayName } content { text } }
                        ... on ViewerCardModLogsModActionsMessage { timestamp content { fallbackString } }
                      }
                    }
                  }
                }
                comments {
                  ... on ModLogsCommentConnection { edges { node { id text timestamp author { login displayName } } } }
                }
              }
            }
        """.trimIndent()

        /** Throws [TwitchApiException] when Twitch refuses (not a moderator there, or no longer). */
        internal fun parse(data: JsonObject): ModUserLogs {
            val logs = data.obj("viewerCardModLogs") ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
            val messages = logs.obj("messages") ?: throw TwitchApiException(200, "Unexpected answer from Twitch")
            messages.str("code")?.let { throw TwitchApiException(200, it) }
            val edges = messages.objects("edges")
            return ModUserLogs(
                entries = edges.mapNotNull { entry(it) }.distinctBy { it.id }, // the IDs are the card's list keys
                count = messages.int("count"),
                next = edges.lastOrNull()?.str("cursor")?.takeIf { it.isNotEmpty() && messages.obj("pageInfo")?.bool("hasNextPage") == true },
                comments = logs.obj("comments")?.objects("edges").orEmpty().mapNotNull { edge ->
                    val c = edge.obj("node") ?: return@mapNotNull null
                    Comment(c.str("id") ?: return@mapNotNull null, c.str("timestamp").orEmpty(), c.name("author").orEmpty(), c.str("text").orEmpty())
                },
            )
        }

        private fun entry(edge: JsonObject): Entry? {
            val node = edge.obj("node") ?: return null
            val content = node.obj("content")
            return when (node.str("__typename")) {
                "ViewerCardModLogsChatMessage" ->
                    Message(node.str("id") ?: return null, node.str("sentAt").orEmpty(), content?.str("text").orEmpty(), node.bool("isDeleted") == true)
                "ViewerCardModLogsCaughtMessage" -> Held(
                    node.str("id") ?: return null, node.str("sentAt").orEmpty(), content?.str("text").orEmpty(),
                    node.str("category").orEmpty(), node.str("status").orEmpty(), node.name("resolver"),
                )
                // These come without an ID.
                "ViewerCardModLogsModActionsMessage" -> {
                    val text = content?.str("fallbackString")?.ifBlank { null } ?: return null
                    val at = node.str("timestamp").orEmpty()
                    Action("$at $text", at, text)
                }
                else -> null
            }
        }

        private fun JsonObject.name(key: String): String? = obj(key)?.let { u -> u.str("displayName")?.ifBlank { null } ?: u.str("login") }
    }
}

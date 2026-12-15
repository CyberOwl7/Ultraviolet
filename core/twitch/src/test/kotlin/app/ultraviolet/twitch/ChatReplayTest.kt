package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.publicapi.ChatReplayGql
import app.ultraviolet.twitch.publicapi.VideoDetailsGql
import app.ultraviolet.twitch.publicapi.ViewerGql
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReplayTest {
    @Test fun `a page of chat replay becomes chat messages`() {
        val page = ChatReplayGql.parse(
            ViewerGql.parseResponse(
                """{"data":{"video":{"comments":{"edges":[
                  {"cursor":"c1","node":{"id":"m1","contentOffsetSeconds":12,"createdAt":"2026-01-01T00:00:12Z",
                    "commenter":{"id":"u1","login":"ann","displayName":"Ann"},
                    "message":{"fragments":[{"text":"hi ","emote":null},{"text":"Kappa","emote":{"emoteID":"25"}}],
                      "userBadges":[{"setID":"subscriber","version":"3"}],"userColor":"#FF0000"}}},
                  {"cursor":"c2","node":{"id":"m2","contentOffsetSeconds":13,"commenter":null,"message":{"fragments":[{"text":"gone"}]}}}],
                  "pageInfo":{"hasNextPage":true}}}}}""",
            ),
            channelId = "9",
        )!!
        assertEquals(1, page.comments.size)
        val c = page.comments.single()
        assertEquals(12, c.offsetSeconds)
        assertEquals("hi Kappa", c.message.text)
        assertEquals("9", c.message.channelId)
        assertTrue(c.message.fragments[1] is Fragment.Emote)
        assertEquals("subscriber", c.message.badges.single().setId)
        assertEquals("c2", page.cursor)
        assertTrue(page.hasNext)
    }

    @Test fun `no video means no page`() {
        assertNull(ChatReplayGql.parse(ViewerGql.parseResponse("""{"data":{"video":null}}"""), "9"))
        val empty = ChatReplayGql.parse(ViewerGql.parseResponse("""{"data":{"video":{"comments":{"edges":[],"pageInfo":{"hasNextPage":false}}}}}"""), "9")!!
        assertTrue(empty.comments.isEmpty())
        assertFalse(empty.hasNext)
    }

    @Test
    fun `video and clip details`() {
        val video = VideoDetailsGql.parse(
            ViewerGql.parseResponse(
                """{"data":{"video":{"title":"Daily","createdAt":"2026-12-02T03:00:00Z","viewCount":931,"owner":{"login":"shorkseven","displayName":"ShorkSeven","profileImageURL":"https://a/p.png"}}}}""",
            ),
            clip = false,
        )!!
        assertEquals("shorkseven", video.login)
        assertEquals("ShorkSeven", video.displayName)
        assertEquals(931, video.views)
        assertEquals("https://a/p.png", video.avatarUrl)
        val clip = VideoDetailsGql.parse(
            ViewerGql.parseResponse("""{"data":{"clip":{"title":"Nice","viewCount":5,"broadcaster":{"login":"x","displayName":"X"}}}}"""),
            clip = true,
        )!!
        assertEquals("x", clip.login)
        assertEquals("Nice", clip.title)
        assertNull(VideoDetailsGql.parse(ViewerGql.parseResponse("""{"data":{"clip":null}}"""), clip = true))
    }
}

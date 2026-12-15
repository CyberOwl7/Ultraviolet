package app.ultraviolet.playback

import app.ultraviolet.settings.NotificationArtwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationPictureTest {
    private val avatar = "https://example.test/avatar.png"

    @Test fun videoFrameIsTheStreamPreviewRenewedWithTheTick() {
        val a = NotificationPicture.url(NotificationArtwork.VideoFrame, "Some_Streamer", avatar, null, 1)
        val b = NotificationPicture.url(NotificationArtwork.VideoFrame, "Some_Streamer", avatar, null, 2)
        assertEquals("https://static-cdn.jtvnw.net/previews-ttv/live_user_some_streamer-640x360.jpg?renewal=1", a)
        assertNotEquals(a, b)
    }

    @Test fun videoFrameWithoutChannelFallsBackToAvatar() {
        assertEquals(avatar, NotificationPicture.url(NotificationArtwork.VideoFrame, " ", avatar, null, 1))
    }

    @Test fun categoryUsesBoxArtElseAvatar() {
        assertEquals("https://static-cdn.jtvnw.net/ttv-boxart/509658-285x380.jpg", NotificationPicture.url(NotificationArtwork.Category, "a", avatar, "509658", 1))
        assertEquals(avatar, NotificationPicture.url(NotificationArtwork.Category, "a", avatar, "", 1))
        assertEquals(avatar, NotificationPicture.url(NotificationArtwork.Category, "a", avatar, "../x", 1))
    }

    @Test fun avatarAndNone() {
        assertEquals(avatar, NotificationPicture.url(NotificationArtwork.Avatar, "a", avatar, "1", 1))
        assertNull(NotificationPicture.url(NotificationArtwork.None, "a", avatar, "1", 1))
    }
}

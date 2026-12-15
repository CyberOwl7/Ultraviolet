package app.ultraviolet.ui.profile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileTextTest {
    @Test fun `video lengths read like a clock`() {
        assertEquals("3:08:33", videoDuration("3h8m33s"))
        assertEquals("4:05", videoDuration("4m5s"))
        assertEquals("0:42", videoDuration("42s"))
        assertNull(videoDuration(""))
        assertNull(videoDuration("soon"))
    }

    @Test fun `panel markdown is drawn simply`() {
        val text = panelText("## Rules\r\n- be **nice**\n* see [my site](https://example.com) or https://twitch.tv/x", Color.Blue)
        assertEquals("Rules\n• be nice\n• see my site or https://twitch.tv/x", text.text)
        val links = text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url }
        assertEquals(listOf("https://example.com", "https://twitch.tv/x"), links)
    }
}

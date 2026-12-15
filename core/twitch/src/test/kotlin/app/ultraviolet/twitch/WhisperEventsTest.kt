package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.WhisperEvents
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhisperEventsTest {
    @Test fun `the documented event`() {
        // https://dev.twitch.tv/docs/eventsub/eventsub-subscription-types/#userwhispermessage
        val event = TwitchJson.parseToJsonElement(
            """{"from_user_id":"423374343","from_user_login":"glowillig","from_user_name":"glowillig",
               "to_user_id":"424596340","to_user_login":"quotrok","to_user_name":"quotrok",
               "whisper_id":"some-whisper-id","whisper":{"text":"a secret"}}""",
        ).jsonObject
        val w = WhisperEvents.parse(event)!!
        assertEquals("423374343", w.fromId)
        assertEquals("glowillig", w.fromName)
        assertEquals("424596340", w.toId)
        assertEquals("a secret", w.text)
        assertEquals("some-whisper-id", w.id)
    }

    @Test fun `no text, no whisper`() {
        assertNull(WhisperEvents.parse(TwitchJson.parseToJsonElement("""{"from_user_id":"1","whisper":{}}""").jsonObject))
    }
}

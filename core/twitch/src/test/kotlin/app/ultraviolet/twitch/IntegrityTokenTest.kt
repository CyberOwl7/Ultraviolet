package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.IntegrityToken
import app.ultraviolet.twitch.playback.PlaybackResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class IntegrityTokenTest {
    private fun paseto(claims: String): String =
        "v4.public." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toByteArray() + ByteArray(64))

    @Test
    fun `reads the token and the headers it is bound to, in any case`() {
        val t = IntegrityToken.fromRequestHeaders(
            mapOf("client-integrity" to " v4.public.x ", "Client-Id" to "kimne", "X-Device-ID" to "dev1"),
            pageUserAgent = "Page/1",
        )!!
        assertEquals("v4.public.x", t.token)
        assertEquals("kimne", t.clientId)
        assertEquals("dev1", t.deviceId)
        assertEquals("Page/1", t.userAgent)
        assertEquals(mapOf("Client-Integrity" to "v4.public.x", "X-Device-Id" to "dev1", "User-Agent" to "Page/1"), t.headers())
    }

    @Test
    fun `no token, nothing copied, and no client id means the website one`() {
        assertNull(IntegrityToken.fromRequestHeaders(mapOf("Client-Id" to "kimne"), null))
        assertNull(IntegrityToken.fromRequestHeaders(mapOf("Client-Integrity" to " "), null))
        assertEquals(PlaybackResolver.WEB_PLAYER_CLIENT_ID, IntegrityToken.fromRequestHeaders(mapOf("Client-Integrity" to "t"), null)!!.clientId)
    }

    @Test
    fun `expiry from the PASETO claims`() {
        assertEquals(1_800_000_000_000, IntegrityToken.expiry(paseto("""{"exp":"2027-01-15T08:00:00Z","device_id":"d"}""")))
        assertEquals(1_800_000_000_000, IntegrityToken.expiry(paseto("""{"exp":1800000000}""")))
        assertNull(IntegrityToken.expiry(paseto("""{"iat":"2027-01-15T08:00:00Z"}""")))
        assertNull(IntegrityToken.expiry("not-a-token"))
        assertNull(IntegrityToken.expiry("v4.public.!!!"))
    }

    @Test
    fun `usable until shortly before it expires`() {
        val t = IntegrityToken("t", "c", null, null, expiresAt = 100_000)
        assertTrue(t.usable(now = 60_000))
        assertFalse(t.usable(now = 80_000))
        assertTrue(t.copy(expiresAt = null).usable(now = Long.MAX_VALUE))
    }
}

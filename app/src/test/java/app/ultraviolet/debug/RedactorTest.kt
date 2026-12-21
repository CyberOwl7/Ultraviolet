package app.ultraviolet.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {
    private fun hidden(input: String, secret: String) {
        val out = Redactor.redact(input)
        assertFalse("'$secret' still in: $out", secret in out)
    }

    @Test fun `oauth and bearer headers`() {
        hidden("Authorization: OAuth s3cr3tt0k3n", "s3cr3tt0k3n")
        hidden("Authorization: Bearer abc.DEF-123_xyz", "abc.DEF-123_xyz")
    }

    @Test fun `token-like parameters and json values`() {
        hidden("refresh_token=r1r2r3r4&grant_type=refresh_token", "r1r2r3r4")
        hidden("""{"access_token":"tok123","expires_in":100}""", "tok123")
        hidden("""{"value":"{\"channel\":\"x\"}","signature":"5ig"}""", "5ig")
        hidden("cookie auth-token=cookievalue; other=1", "cookievalue")
    }

    @Test fun `url queries go, host and path stay`() {
        val out = Redactor.redact("GET https://usher.ttvnw.net/api/channel/hls/foo.m3u8?sig=abc&token=xyz failed")
        assertTrue(out, out.contains("https://usher.ttvnw.net/api/channel/hls/foo.m3u8?"))
        assertFalse(out, "abc" in out || "xyz" in out)
    }

    @Test fun `e-mail and ip addresses`() {
        hidden("mail me at someone@example.com", "someone@example.com")
        hidden("OBS at 192.168.1.20:4455", "192.168.1.20")
    }

    @Test fun `github and web tokens`() {
        hidden("token ghp_0123456789ABCDEFghijklmnopqrstuvWXYZ set", "ghp_0123456789ABCDEFghijklmnopqrstuvWXYZ")
        hidden("github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyz", "abcdefghijklmnopqrstuvwxyz")
        hidden("jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0In0.c2lnbmF0dXJl end", "eyJzdWIiOiIxMjM0In0")
        hidden("integrity v4.public.eyJjbGllbnRfaWQiOiJhYmMifQ_sig-part", "eyJjbGllbnRfaWQiOiJhYmMifQ")
    }

    @Test fun `bare twitch tokens`() {
        hidden("token was 0123456789abcdefghijklmnopqrst here", "0123456789abcdefghijklmnopqrst")
    }

    @Test fun `the piece of an answer a JSON error quotes`() {
        val out = Redactor.redact(
            "SerializationException: Unexpected JSON token at offset 61: Trailing comma at path: $\n" +
                "JSON input: {\"data\":{\"user\":{\"login\":\"somebody\",\"displayName\":\"Some Body\",,}}}\n" +
                "the next line stays",
        )
        assertFalse(out, "somebody" in out || "Some Body" in out)
        assertTrue(out, out.contains("Unexpected JSON token at offset 61") && out.contains("the next line stays"))
    }

    @Test fun `ordinary text is untouched`() {
        val text = "Stream failed: HTTP 404 after 3 retries (quality 1080p60, 2 stalls)"
        assertEquals(text, Redactor.redact(text))
    }
}

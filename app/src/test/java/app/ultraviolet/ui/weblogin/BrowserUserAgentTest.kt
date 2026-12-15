package app.ultraviolet.ui.weblogin

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserUserAgentTest {
    @Test fun `web view markers are removed`() {
        val webView = "Mozilla/5.0 (Linux; Android 15; SM-S938B Build/AP3A; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 15; SM-S938B Build/AP3A) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.6778.135 Mobile Safari/537.36",
            browserUserAgent(webView),
        )
    }

    @Test
    fun `client hints say Chrome instead of Android WebView`() {
        val brands = listOf("Chromium" to "158", "Android WebView" to "158", "Not=A?Brand" to "24")
        assertEquals(listOf("Chromium" to "158", "Google Chrome" to "158", "Not=A?Brand" to "24"), chromeBrands(brands))
        assertEquals(null, chromeBrands(listOf("Chromium" to "158")))
    }
}

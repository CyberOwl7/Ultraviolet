package app.ultraviolet.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class TokenCipherTest {
    /** Android's Keystore, failing the next times with [failures]. */
    private class FakeKeys : TokenCipher.Keys {
        var key: SecretKey? = null
        var made = 0
        val failures = ArrayDeque<Exception>()

        override fun find(): SecretKey? {
            failures.removeFirstOrNull()?.let { throw it }
            return key
        }

        override fun create(): SecretKey {
            made++
            return KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
        }
    }

    private val keys = FakeKeys()
    private var waited = 0L
    private val cipher = TokenCipher(keys) { waited += it }

    @Test fun `what was encrypted is decrypted`() {
        val sealed = cipher.encrypt("token ü")
        assertNotEquals(sealed, cipher.encrypt("token ü"))
        assertEquals("token ü", cipher.decrypt(sealed))
        assertEquals(1, keys.made)
    }

    @Test fun `a Keystore that fails for a moment costs no login`() {
        val sealed = cipher.encrypt("token")
        repeat(3) { keys.failures += KeyStoreException("busy") }
        assertEquals("token", cipher.decrypt(sealed))
        repeat(3) { keys.failures += KeyStoreException("busy") }
        assertEquals("token", cipher.decrypt(cipher.encrypt("token")))
        assertEquals(1, keys.made)
        assertEquals("token", cipher.decrypt(sealed))
    }

    @Test fun `one that keeps failing makes no new key either`() {
        val sealed = cipher.encrypt("token")
        repeat(10) { keys.failures += KeyStoreException("down") }
        assertNull(cipher.decrypt(sealed))
        assertTrue(runCatching { cipher.encrypt("other") }.isFailure)
        keys.failures.clear()
        assertEquals("token", cipher.decrypt(sealed))
        assertEquals(1, keys.made)
        assertTrue(waited < 3_000)
    }

    @Test fun `reading never makes a key`() {
        val sealed = cipher.encrypt("token")
        keys.key = null
        assertNull(cipher.decrypt(sealed))
        assertEquals(1, keys.made)
    }

    @Test fun `a key that is broken for good is replaced when something new is kept`() {
        cipher.encrypt("token")
        keys.failures += UnrecoverableKeyException("gone")
        val sealed = cipher.encrypt("new login")
        assertEquals(2, keys.made)
        assertEquals("new login", cipher.decrypt(sealed))
    }

    @Test fun `data that was changed isn't decrypted, nor tried again`() {
        val sealed = cipher.encrypt("token")
        assertNull(cipher.decrypt(sealed.replaceRange(20, 21, if (sealed[20] == 'A') "B" else "A")))
        assertNull(cipher.decrypt("not base64!"))
        assertEquals(0L, waited)
        assertNull(cipher.decrypt(""))
    }
}

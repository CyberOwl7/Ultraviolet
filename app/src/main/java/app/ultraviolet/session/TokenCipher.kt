package app.ultraviolet.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypts the stored login with an AES key that lives in the Android Keystore and never leaves it. A copy of the
 * app's files (backup, root) without the key is useless; that is also why backups are turned off in the manifest.
 *
 * The key is only made for something new to encrypt. Android's Keystore is a service of its own that can fail for a
 * moment (busy, just restarted): a new key made because the old one wasn't found right then would take its place, and
 * everything encrypted before it (all logins, the OBS and proxy passwords) would be lost for good.
 */
@Singleton
class TokenCipher internal constructor(private val keys: Keys, private val pause: (Long) -> Unit) {
    @Inject constructor() : this(PhoneKeys, Thread::sleep)

    /** Where the key is kept. */
    internal interface Keys {
        /** Null when there is none. */
        fun find(): SecretKey?
        /** Replaces the one there is. */
        fun create(): SecretKey
    }

    /** One caller at a time: two that both find no key would each make one, and the second replaces the first's. */
    @Synchronized
    fun encrypt(plain: String): String {
        val key = try {
            retried { keys.find() }
        } catch (_: UnrecoverableKeyException) {
            null // broken for good, and what it encrypted with it: without a new one no login could be kept again
        } ?: keys.create()
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(sealed)
    }

    /** Null when the data can't be decrypted (e.g. the key was lost after a restore); treat as logged out. */
    fun decrypt(encoded: String): String? = runCatching {
        val sealed = Base64.getDecoder().decode(encoded)
        retried {
            val key = keys.find() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV_BYTES))
            String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), Charsets.UTF_8)
        }
    }.getOrNull()

    /** [block], a few times over when the Keystore fails; not when it says the key or the data is the wrong one. */
    private inline fun <T> retried(block: () -> T): T {
        for (wait in RETRY_WAITS_MS) {
            try {
                return block()
            } catch (e: Exception) {
                if (e is AEADBadTagException || e is UnrecoverableKeyException) throw e
                pause(wait)
            }
        }
        return block()
    }

    private object PhoneKeys : Keys {
        private fun store() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

        override fun find(): SecretKey? {
            val store = store()
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            check(!store.containsAlias(ALIAS)) { "The key is there, but wasn't given out" }
            return null
        }

        override fun create(): SecretKey {
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "ultraviolet.session"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        val RETRY_WAITS_MS = longArrayOf(50, 150, 300)
    }
}

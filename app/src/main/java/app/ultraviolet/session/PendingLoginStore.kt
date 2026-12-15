package app.ultraviolet.session

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.auth.DeviceCode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The login code the user is approving in the browser, kept until the login ends. While they approve, the app sits
 * in the background and the phone may close it (Samsung does so readily); with the code kept, the reopened app picks
 * up the wait instead of starting over and losing the approval. Encrypted like the session.
 */
@Singleton
class PendingLoginStore @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: TokenCipher,
) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("pending_login") }
    private val key = stringPreferencesKey("code")

    @Serializable
    private data class Saved(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresAtEpochSeconds: Long,
        val intervalSeconds: Int,
    )

    suspend fun save(code: DeviceCode, nowEpochSeconds: Long = now()) {
        val saved = Saved(
            code.deviceCode, code.userCode, code.verificationUri,
            nowEpochSeconds + code.expiresInSeconds, code.intervalSeconds,
        )
        // Not keeping it only costs the resume after the app is closed: the login itself goes on.
        runCatching { store.edit { it[key] = cipher.encrypt(TwitchJson.encodeToString(Saved.serializer(), saved)) } }
    }

    /** The code still waiting for approval, with the time it has left, or null if there's none or it expired. */
    suspend fun load(nowEpochSeconds: Long = now()): DeviceCode? {
        val saved = runCatching {
            store.data.first()[key]?.let(cipher::decrypt)?.let { TwitchJson.decodeFromString(Saved.serializer(), it) }
        }.getOrNull() ?: return null
        val left = saved.expiresAtEpochSeconds - nowEpochSeconds
        // Too little time left to approve: start over rather than show a code that dies in seconds.
        if (left < MIN_SECONDS_LEFT) {
            clear()
            return null
        }
        return DeviceCode(saved.deviceCode, saved.userCode, saved.verificationUri, left.toInt(), saved.intervalSeconds)
    }

    suspend fun clear() {
        runCatching { store.edit { it.remove(key) } }
    }

    private fun now() = System.currentTimeMillis() / 1000

    private companion object {
        const val MIN_SECONDS_LEFT = 60
    }
}

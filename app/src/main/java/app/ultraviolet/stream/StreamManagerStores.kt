package app.ultraviolet.stream

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.session.TokenCipher
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.storage.setAside
import app.ultraviolet.twitch.obs.ObsConfig
import app.ultraviolet.twitch.stream.StreamPreset
import app.ultraviolet.twitch.stream.StreamPresets
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

// Own DataStore files for the stream manager, so this area never edits the shared settings store.
private val Context.obsStore by guardedDataStore("obs")
private val Context.presetStore by guardedDataStore("stream_presets")

/**
 * Where the user's OBS is and its obs-websocket password. The password is encrypted with [TokenCipher] (Android
 * Keystore key), like the Twitch login; if the key is lost (e.g. after a restore) the password just reads as empty
 * and the user enters it again.
 */
@Singleton
class ObsSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: TokenCipher,
) {
    private val hostKey = stringPreferencesKey("host")
    private val portKey = intPreferencesKey("port")
    private val passwordKey = stringPreferencesKey("password_encrypted")
    private val confirmScenesKey = booleanPreferencesKey("confirm_scene_switch_while_live")

    /** The saved connection, or null before the user has set one up. */
    suspend fun current(): ObsConfig? = withContext(Dispatchers.IO) { // Keystore decryption is disk/IPC work
        val prefs = context.obsStore.data.first()
        val host = prefs[hostKey]?.takeIf { it.isNotBlank() } ?: return@withContext null
        val password = prefs[passwordKey]?.let(cipher::decrypt) ?: ""
        ObsConfig(host, prefs[portKey] ?: ObsConfig.DEFAULT_PORT, password)
    }

    suspend fun save(config: ObsConfig) {
        val encrypted = withContext(Dispatchers.IO) { config.password.takeIf { it.isNotEmpty() }?.let(cipher::encrypt) }
        context.obsStore.edit { prefs ->
            prefs[hostKey] = config.host.trim()
            prefs[portKey] = config.port
            if (encrypted == null) prefs.remove(passwordKey) else prefs[passwordKey] = encrypted
        }
    }

    suspend fun forget() {
        context.obsStore.edit { it.clear() }
    }

    /** Ask before switching scenes while OBS is streaming (off by default: switching scenes is routine). */
    val confirmScenesWhileLive: Flow<Boolean> = context.obsStore.data.map { it[confirmScenesKey] ?: false }

    suspend fun setConfirmScenesWhileLive(on: Boolean) {
        context.obsStore.edit { it[confirmScenesKey] = on }
    }
}

/** Saved stream info presets (title, category, tags), as versioned JSON in their own DataStore. */
@Singleton
class StreamPresetStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val key = stringPreferencesKey("presets_json")

    val presets: Flow<List<StreamPreset>> = context.presetStore.data.map { StreamPresets.decode(it[key]) }

    /** Adds [preset], replacing one with the same name. */
    suspend fun save(preset: StreamPreset) = update { list -> list.filterNot { it.name.equals(preset.name, ignoreCase = true) } + preset }

    suspend fun delete(name: String) = update { list -> list.filterNot { it.name == name } }

    /** Logging out: they are for the account's own channel. */
    suspend fun clear() {
        context.presetStore.edit { it.clear() }
    }

    private suspend fun update(change: (List<StreamPreset>) -> List<StreamPreset>) {
        context.presetStore.edit { prefs ->
            val stored = StreamPresets.decodeOrNull(prefs[key])
            if (stored == null) prefs.setAside(key)
            prefs[key] = StreamPresets.encode(change(stored.orEmpty()))
        }
    }
}

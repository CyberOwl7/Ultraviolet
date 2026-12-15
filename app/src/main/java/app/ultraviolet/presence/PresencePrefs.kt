package app.ultraviolet.presence

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.presencePrefs by preferencesDataStore("presence")

/** DataStore "presence": the companion's settings (no tokens; the web login stays in WebLoginStore). */
@Singleton
class PresencePrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val enabledKey = booleanPreferencesKey("enabled")
    private val channelsKey = stringPreferencesKey("channels")
    private val pickedKey = stringSetPreferencesKey("picked")
    private val whenKey = stringPreferencesKey("when")
    private val networkKey = stringPreferencesKey("network")
    private val limitKey = intPreferencesKey("limit_minutes")
    private val siteKey = stringPreferencesKey("site")

    val settings: Flow<PresenceSettings> = context.presencePrefs.data.map { p ->
        PresenceSettings(
            enabled = p[enabledKey] ?: false,
            channels = p.enum(channelsKey, PresenceChannels.All),
            picked = p[pickedKey].orEmpty(),
            whenToRun = p.enum(whenKey, PresenceWhen.Watching),
            network = p.enum(networkKey, PresenceNetwork.WifiOnly),
            limitMinutes = p[limitKey]?.takeIf { it in PresenceSettings.LIMITS } ?: PresenceSettings.DEFAULT_LIMIT,
            site = p.enum(siteKey, PresenceSite.Desktop),
        )
    }.distinctUntilChanged()

    suspend fun setEnabled(on: Boolean) = context.presencePrefs.edit { it[enabledKey] = on }
    suspend fun setChannels(value: PresenceChannels) = context.presencePrefs.edit { it[channelsKey] = value.name }
    suspend fun setWhen(value: PresenceWhen) = context.presencePrefs.edit { it[whenKey] = value.name }
    suspend fun setNetwork(value: PresenceNetwork) = context.presencePrefs.edit { it[networkKey] = value.name }
    suspend fun setLimit(minutes: Int) = context.presencePrefs.edit { it[limitKey] = minutes }
    suspend fun setSite(value: PresenceSite) = context.presencePrefs.edit { it[siteKey] = value.name }

    suspend fun setPicked(login: String, on: Boolean) = context.presencePrefs.edit {
        val l = login.lowercase()
        val now = it[pickedKey].orEmpty()
        it[pickedKey] = if (on) now + l else now - l
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, default: E): E =
        this[key]?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}

package app.ultraviolet.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.emotes.EmoteProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settings by guardedDataStore("settings")

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val goLive = booleanPreferencesKey("notify_go_live")
    private val knownLive = stringSetPreferencesKey("known_live_ids")
    private val blockAdsKey = booleanPreferencesKey("block_ads")
    private val supportedKey = stringSetPreferencesKey("support_mode_channels") // "id:login"

    /** Take Twitch's ads out of streams (off by default). */
    val blockAds: Flow<Boolean> = context.settings.data.map { it[blockAdsKey] ?: false }.distinctUntilChanged()

    suspend fun setBlockAds(on: Boolean) {
        context.settings.edit { it[blockAdsKey] = on }
    }

    private val backupKey = booleanPreferencesKey("ad_backup_stream")

    /** During a blocked ad break, try to keep watching an ad-free copy of the stream instead of waiting. */
    val keepPlayingDuringAds: Flow<Boolean> = context.settings.data.map { it[backupKey] ?: true }.distinctUntilChanged()

    suspend fun setKeepPlayingDuringAds(on: Boolean) {
        context.settings.edit { it[backupKey] = on }
    }

    private val restoreSoundKey = booleanPreferencesKey("restore_muted_sound")

    /** Parts of past videos that Twitch muted play with their sound where Twitch still has it (playback/RestoredSound). */
    val restoreMutedSound: Flow<Boolean> = context.settings.data.map { it[restoreSoundKey] ?: true }.distinctUntilChanged()

    suspend fun setRestoreMutedSound(on: Boolean) {
        context.settings.edit { it[restoreSoundKey] = on }
    }

    private val proxyOnKey = booleanPreferencesKey("proxy_enabled")
    private val proxyUrlKey = androidx.datastore.preferences.core.stringPreferencesKey("proxy_template")
    private val proxyRiskKey = booleanPreferencesKey("proxy_risk_accepted")

    /** An optional third-party proxy for stream playlists (see PlaybackResolver.liveViaProxy). */
    data class Proxy(val enabled: Boolean, val template: String, val riskAccepted: Boolean) {
        val usable: Boolean get() = enabled && riskAccepted && app.ultraviolet.twitch.playback.PlaybackResolver.isValidProxyTemplate(template)
    }

    val proxy: Flow<Proxy> = context.settings.data.map {
        Proxy(it[proxyOnKey] ?: false, it[proxyUrlKey] ?: "", it[proxyRiskKey] ?: false)
    }.distinctUntilChanged()

    suspend fun setProxyEnabled(on: Boolean, riskAccepted: Boolean) {
        context.settings.edit {
            it[proxyOnKey] = on
            if (riskAccepted) it[proxyRiskKey] = true
        }
    }

    suspend fun setProxyTemplate(template: String) {
        context.settings.edit { it[proxyUrlKey] = template.trim() }
    }

    /** Channels in Support mode, whose ads always play: channel ID -> login. */
    val supportedChannels: Flow<Map<String, String>> = context.settings.data.map { prefs ->
        prefs[supportedKey].orEmpty().associate { it.substringBefore(':') to it.substringAfter(':') }
    }.distinctUntilChanged()

    suspend fun setSupported(channelId: String, login: String, on: Boolean) {
        context.settings.edit { prefs ->
            val others = prefs[supportedKey].orEmpty().filterNot { it.substringBefore(':') == channelId }.toSet()
            prefs[supportedKey] = if (on) others + "$channelId:$login" else others
        }
    }

    private fun emotesKey(provider: EmoteProvider) = booleanPreferencesKey("emotes_${provider.name.lowercase()}")

    /** The third-party emote services shown in chat (7TV, BTTV and FFZ are all on by default). */
    val emoteProviders: Flow<Set<EmoteProvider>> = context.settings.data.map { prefs ->
        EmoteProvider.entries.filter { it != EmoteProvider.Twitch && prefs[emotesKey(it)] ?: true }.toSet()
    }.distinctUntilChanged()

    suspend fun setEmoteProvider(provider: EmoteProvider, on: Boolean) {
        context.settings.edit { it[emotesKey(provider)] = on }
    }

    val goLiveNotifications: Flow<Boolean> = context.settings.data.map { it[goLive] ?: false }.distinctUntilChanged()

    suspend fun setGoLiveNotifications(on: Boolean) {
        context.settings.edit {
            it[goLive] = on
            if (!on) it.remove(knownLive) // next time starts from a fresh baseline instead of a burst of old news
        }
    }

    /** The channel IDs that were live at the last check, or null before the first check. */
    suspend fun knownLive(): Set<String>? = context.settings.data.first()[knownLive]

    suspend fun setKnownLive(ids: Set<String>) {
        context.settings.edit { it[knownLive] = ids }
    }
}

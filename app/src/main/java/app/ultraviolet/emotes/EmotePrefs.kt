package app.ultraviolet.emotes

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.emotePrefsStore by preferencesDataStore("emote_prefs")

/** Emote settings of this feature (the per-service switches stay in SettingsStore, where they were). */
@Singleton
class EmotePrefs @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.emotePrefsStore
    private val precacheKey = booleanPreferencesKey("precache_followed")
    private val gifKey = booleanPreferencesKey("gif_previews")
    private val recentKey = intPreferencesKey("recent_count")
    private val plainKey = booleanPreferencesKey("suggest_plain_words")
    private val avatarsKey = booleanPreferencesKey("suggest_avatars")

    /** How many recently used emotes the picker shows. */
    val recentCount: Flow<Int> = setting { (it[recentKey] ?: DEFAULT_RECENT).coerceIn(MIN_RECENT, MAX_RECENT) }

    /** Suggest emotes and chatters for any word typed, not only after ":" or "@". */
    val suggestPlainWords: Flow<Boolean> = setting { it[plainKey] ?: true }

    /** Chatter suggestions show the person's avatar. */
    val suggestAvatars: Flow<Boolean> = setting { it[avatarsKey] ?: true }

    /**
     * Download the emotes of followed and saved channels that were live in the last 7 days in the background
     * ([EmoteCacheWorker]). On by default; it only runs under BackgroundDownloads' rules (Wi-Fi only by default).
     */
    val precache: Flow<Boolean> = setting { it[precacheKey] ?: true }

    /** Small previews of GIF links in chat. Off by default: a preview loads an image from the linked site. */
    val gifPreviews: Flow<Boolean> = setting { it[gifKey] ?: false }

    suspend fun setRecentCount(n: Int) = set(recentKey, n.coerceIn(MIN_RECENT, MAX_RECENT))
    suspend fun setSuggestPlainWords(on: Boolean) = set(plainKey, on)
    suspend fun setSuggestAvatars(on: Boolean) = set(avatarsKey, on)
    suspend fun setPrecache(on: Boolean) = set(precacheKey, on)
    suspend fun setGifPreviews(on: Boolean) = set(gifKey, on)

    private fun <T> setting(read: (Preferences) -> T): Flow<T> = store.data.map { read(it) }.distinctUntilChanged()

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    companion object {
        const val DEFAULT_RECENT = 30
        const val MIN_RECENT = 6
        const val MAX_RECENT = 200
        val RECENT_CHOICES = listOf(12, 18, 24, 30, 48, 60, 100, 200)
    }
}

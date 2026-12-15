package app.ultraviolet.emotes

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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
class EmotePrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val precacheKey = booleanPreferencesKey("precache_followed")
    private val gifKey = booleanPreferencesKey("gif_previews")
    private val recentKey = androidx.datastore.preferences.core.intPreferencesKey("recent_count")
    private val plainKey = booleanPreferencesKey("suggest_plain_words")
    private val avatarsKey = booleanPreferencesKey("suggest_avatars")

    /** How many recently used emotes the picker shows. */
    val recentCount: Flow<Int> = context.emotePrefsStore.data.map { (it[recentKey] ?: DEFAULT_RECENT).coerceIn(MIN_RECENT, MAX_RECENT) }.distinctUntilChanged()

    /** Suggest emotes and chatters for any word typed, not only after ":" or "@". */
    val suggestPlainWords: Flow<Boolean> = context.emotePrefsStore.data.map { it[plainKey] ?: true }.distinctUntilChanged()

    /** Chatter suggestions show the person's avatar. */
    val suggestAvatars: Flow<Boolean> = context.emotePrefsStore.data.map { it[avatarsKey] ?: true }.distinctUntilChanged()

    suspend fun setRecentCount(n: Int) { context.emotePrefsStore.edit { it[recentKey] = n.coerceIn(MIN_RECENT, MAX_RECENT) } }
    suspend fun setSuggestPlainWords(on: Boolean) { context.emotePrefsStore.edit { it[plainKey] = on } }
    suspend fun setSuggestAvatars(on: Boolean) { context.emotePrefsStore.edit { it[avatarsKey] = on } }

    companion object {
        const val DEFAULT_RECENT = 30
        const val MIN_RECENT = 6
        const val MAX_RECENT = 200
        val RECENT_CHOICES = listOf(12, 18, 24, 30, 48, 60, 100, 200)
    }

    /**
     * Download the emotes of followed and saved channels that were live in the last 7 days in the background
     * ([EmoteCacheWorker]). On by default; it only runs under BackgroundDownloads' rules (Wi-Fi only by default).
     */
    val precache: Flow<Boolean> = context.emotePrefsStore.data.map { it[precacheKey] ?: true }.distinctUntilChanged()

    /** Small previews of GIF links in chat. Off by default: a preview loads an image from the linked site. */
    val gifPreviews: Flow<Boolean> = context.emotePrefsStore.data.map { it[gifKey] ?: false }.distinctUntilChanged()

    suspend fun setPrecache(on: Boolean) {
        context.emotePrefsStore.edit { it[precacheKey] = on }
    }

    suspend fun setGifPreviews(on: Boolean) {
        context.emotePrefsStore.edit { it[gifKey] = on }
    }
}

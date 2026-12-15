package app.ultraviolet.chat

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.chat.ChatLogArchive
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.chatHistorySettings by preferencesDataStore("chat_history")

data class ChatHistoryPrefs(
    /** Keep the chat the app shows on the phone ([ChatLog]) and show it again when the channel opens. */
    val keepLocal: Boolean = true,
    /** Ask a third-party chat logger for the messages from before the app joined ([app.ultraviolet.twitch.chat.RecentMessages]). */
    val loadRecent: Boolean = true,
    /** Earlier messages put above the chat when a channel opens. */
    val onOpen: Int = DEFAULT_ON_OPEN,
    /** Days the phone keeps chat ([ChatLog]). */
    val keepDays: Int = DEFAULT_KEEP_DAYS,
    /** "Load earlier messages" may also ask a chat log service ([ChatLogArchive]) once the phone has no older chat. */
    val loadArchive: Boolean = true,
    /** The chat log service's address (justlog / rustlog API). */
    val archiveUrl: String = ChatLogArchive.DEFAULT_URL,
) {
    companion object {
        const val DEFAULT_ON_OPEN = 500
        const val DEFAULT_KEEP_DAYS = 30
        /** recent-messages keeps at most 800 lines per channel, so more than that would only come from the phone. */
        val ON_OPEN_OPTIONS = listOf(150, 300, 500, 800)
        val KEEP_DAYS_OPTIONS = listOf(7, 30, 90)
    }
}

@Singleton
class ChatHistorySettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val keepKey = booleanPreferencesKey("keep_local")
    private val recentKey = booleanPreferencesKey("load_recent")
    private val onOpenKey = intPreferencesKey("on_open")
    private val keepDaysKey = intPreferencesKey("keep_days")
    private val archiveKey = booleanPreferencesKey("load_archive")
    private val archiveUrlKey = stringPreferencesKey("archive_url")

    val prefs: Flow<ChatHistoryPrefs> = context.chatHistorySettings.data.map {
        val d = ChatHistoryPrefs()
        ChatHistoryPrefs(
            keepLocal = it[keepKey] ?: d.keepLocal,
            loadRecent = it[recentKey] ?: d.loadRecent,
            onOpen = it[onOpenKey] ?: d.onOpen,
            keepDays = it[keepDaysKey] ?: d.keepDays,
            loadArchive = it[archiveKey] ?: d.loadArchive,
            archiveUrl = it[archiveUrlKey]?.takeIf { url -> url.isNotBlank() } ?: d.archiveUrl,
        )
    }.distinctUntilChanged()

    suspend fun setKeepLocal(on: Boolean) = context.chatHistorySettings.edit { it[keepKey] = on }
    suspend fun setLoadRecent(on: Boolean) = context.chatHistorySettings.edit { it[recentKey] = on }
    suspend fun setOnOpen(count: Int) = context.chatHistorySettings.edit { it[onOpenKey] = count }
    suspend fun setKeepDays(days: Int) = context.chatHistorySettings.edit { it[keepDaysKey] = days }
    suspend fun setLoadArchive(on: Boolean) = context.chatHistorySettings.edit { it[archiveKey] = on }

    /** Blank goes back to the default service. */
    suspend fun setArchiveUrl(url: String) = context.chatHistorySettings.edit {
        if (url.isBlank()) it.remove(archiveUrlKey) else it[archiveUrlKey] = url.trim().trimEnd('/')
    }
}

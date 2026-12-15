package app.ultraviolet.chat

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

private val Context.chatHistorySettings by preferencesDataStore("chat_history")

data class ChatHistoryPrefs(
    /** Keep the chat the app shows on the phone ([ChatLog]) and show it again when the channel opens. */
    val keepLocal: Boolean = true,
    /** Ask a third-party chat logger for the messages from before the app joined ([app.ultraviolet.twitch.chat.RecentMessages]). */
    val loadRecent: Boolean = true,
)

@Singleton
class ChatHistorySettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val keepKey = booleanPreferencesKey("keep_local")
    private val recentKey = booleanPreferencesKey("load_recent")

    val prefs: Flow<ChatHistoryPrefs> = context.chatHistorySettings.data.map {
        val d = ChatHistoryPrefs()
        ChatHistoryPrefs(it[keepKey] ?: d.keepLocal, it[recentKey] ?: d.loadRecent)
    }.distinctUntilChanged()

    suspend fun setKeepLocal(on: Boolean) = context.chatHistorySettings.edit { it[keepKey] = on }
    suspend fun setLoadRecent(on: Boolean) = context.chatHistorySettings.edit { it[recentKey] = on }
}

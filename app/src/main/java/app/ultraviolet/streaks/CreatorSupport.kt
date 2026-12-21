package app.ultraviolet.streaks

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.creatorSupportStore by preferencesDataStore("creator_support")

/**
 * Creator support: lurk the app creator's channel in the background while it is live ([enabled]), optionally ahead of
 * the auto-lurk list ([priority]). [prompted]: the one-time question was asked (whatever the answer).
 */
data class CreatorSupportPrefs(
    val enabled: Boolean = false,
    val priority: Boolean = false,
    val prompted: Boolean = false,
    val firstSeenMillis: Long = 0L,
    /** The creator's channel on top of Browse's search until something else is typed (ChannelRanking.pinsCreator). */
    val pinInSearch: Boolean = true,
)

/**
 * Opt-in support for the app's creator: their Twitch channel joins the background lurk (BackgroundLurk, see
 * StreakWorker) like a channel on the auto-lurk list, even with auto-lurk itself off. Asked about once, about
 * [PROMPT_AFTER_MS] after the app was first opened ([shouldPrompt]); Settings › Creator support has the switch after that.
 *
 * The channel is known by its Twitch user ID ([CREATOR_ID]): IDs never change, so a name change is followed (the
 * login kept here is refreshed from the ID). A setting, not account data: logging out keeps it.
 */
@Singleton
class CreatorSupport @Inject constructor(
    @ApplicationContext private val context: Context,
    private val directory: ChannelDirectory,
) {
    private val enabledKey = booleanPreferencesKey("enabled")
    private val priorityKey = booleanPreferencesKey("priority")
    private val promptedKey = booleanPreferencesKey("prompted")
    private val firstSeenKey = longPreferencesKey("first_seen")
    private val pinKey = booleanPreferencesKey("pin_in_search")
    private val idKey = stringPreferencesKey("creator_id")
    private val loginKey = stringPreferencesKey("creator_login")
    private val refreshedKey = longPreferencesKey("creator_refreshed")

    val prefs: Flow<CreatorSupportPrefs> = context.creatorSupportStore.data.map {
        CreatorSupportPrefs(
            it[enabledKey] ?: false, it[priorityKey] ?: false, it[promptedKey] ?: false, it[firstSeenKey] ?: 0L,
            pinInSearch = it[pinKey] ?: true,
        )
    }

    suspend fun current(): CreatorSupportPrefs = prefs.first()

    /** The creator's current login (the last one seen; [CREATOR_LOGIN] until looked up). */
    val login: Flow<String> = context.creatorSupportStore.data.map { it[loginKey] ?: CREATOR_LOGIN }

    suspend fun setEnabled(on: Boolean) {
        context.creatorSupportStore.edit { it[enabledKey] = on }
        if (on) StreakWorker.schedule(context, true)
    }

    suspend fun setPriority(on: Boolean) = context.creatorSupportStore.edit { it[priorityKey] = on }

    suspend fun setPinInSearch(on: Boolean) = context.creatorSupportStore.edit { it[pinKey] = on }

    /** The one-time question was answered or dismissed: it isn't asked again. */
    suspend fun setPrompted() = context.creatorSupportStore.edit { it[promptedKey] = true }

    /** Notes the app's first use (once) and whether the one-time question is due now. */
    suspend fun checkPrompt(now: Long = System.currentTimeMillis()): Boolean {
        var first = 0L
        context.creatorSupportStore.edit { p ->
            first = p[firstSeenKey] ?: now.also { p[firstSeenKey] = it }
        }
        val p = current()
        return shouldPrompt(first, p.prompted, p.enabled, now)
    }

    /** App start: keeps the background check running for creator support (logging out or emptying the lists stops it). */
    suspend fun ensureScheduled() {
        if (current().enabled) StreakWorker.schedule(context, true)
    }

    /**
     * The creator's channel for the background check, by its user ID ([CREATOR_ID]: a rename doesn't lose it); the
     * login is refreshed from the ID about once a day.
     */
    suspend fun channel(now: Long = System.currentTimeMillis()): StreakChannel {
        val p = context.creatorSupportStore.data.first()
        val id = p[idKey] ?: CREATOR_ID
        val login = p[loginKey] ?: CREATOR_LOGIN
        if (now - (p[refreshedKey] ?: 0L) < REFRESH_MS) return StreakChannel(id, login)
        val user = catching { directory.usersById(listOf(id)).firstOrNull() }.orElse { e ->
            DebugLog.warn(TAG, "Creator channel not looked up: ${e.javaClass.simpleName}")
            return StreakChannel(id, login)
        }
        if (user == null) {
            // Gone by that ID (banned, deleted) for now: keep what is known.
            DebugLog.warn(TAG, "Creator channel not found")
            return StreakChannel(id, login)
        }
        remember(user.id, user.login, now)
        return StreakChannel(user.id, user.login.lowercase())
    }

    /** A live stream of the creator's channel told its current login: keep it (a name change). */
    suspend fun sawLogin(id: String, login: String) {
        val p = context.creatorSupportStore.data.first()
        if ((p[idKey] ?: CREATOR_ID) == id && (p[loginKey] ?: CREATOR_LOGIN) != login.lowercase()) {
            context.creatorSupportStore.edit { it[loginKey] = login.lowercase() }
            DebugLog.log(TAG, "Creator channel renamed")
        }
    }

    private suspend fun remember(id: String, login: String, now: Long) = context.creatorSupportStore.edit {
        it[idKey] = id
        it[loginKey] = login.lowercase()
        it[refreshedKey] = now
    }

    companion object {
        private const val TAG = "creator"

        /** The creator's Twitch user ID: never changes, so the channel is followed through name changes. */
        const val CREATOR_ID = "59124404"

        /** The creator's login when this was written; shown until the ID's current login is read. */
        const val CREATOR_LOGIN = "shorkseven"

        /** About a week of use before the one-time question. */
        const val PROMPT_AFTER_MS = 7L * 24 * 60 * 60 * 1000

        /** How often the creator's login is read again from their ID. */
        const val REFRESH_MS = 24L * 60 * 60 * 1000

        /** Asked once, [PROMPT_AFTER_MS] after the first use, and not when it is already on. */
        fun shouldPrompt(firstSeenMillis: Long, prompted: Boolean, enabled: Boolean, now: Long): Boolean =
            !prompted && !enabled && firstSeenMillis > 0 && now - firstSeenMillis >= PROMPT_AFTER_MS
    }
}

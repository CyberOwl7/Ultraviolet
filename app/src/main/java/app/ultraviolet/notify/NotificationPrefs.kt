package app.ultraviolet.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

private val Context.notificationPrefs by preferencesDataStore("notifications")

/** What happens between [NotifyPrefs.quietStart] and [NotifyPrefs.quietEnd]. */
enum class QuietMode {
    /** No quiet hours. */
    Off,

    /** Checks go on (so nothing piles up), but no notification is shown. */
    NoNotifications,

    /** No checks at all (least battery); channels still live afterwards are announced at the first check. */
    NoChecks,
}

/** Which channels' go-live notifications are shown. */
enum class NotifyScope {
    /** Every followed or saved channel whose bell is on. */
    All,

    /** Only channels starred as favorites (channel screen ⋮ › Favorite for notifications). */
    Favorites,
}

data class NotifyPrefs(
    /** Minutes between checks; WorkManager's minimum for periodic work is 15. */
    val intervalMinutes: Int = DEFAULT_INTERVAL,
    val quietMode: QuietMode = QuietMode.Off,
    /** Minutes after midnight, local time. */
    val quietStart: Int = 22 * 60,
    val quietEnd: Int = 7 * 60,
    /** Channels that never notify: id -> login. */
    val muted: Map<String, String> = emptyMap(),
    val scope: NotifyScope = NotifyScope.All,
    /** Favorite channels: id -> login. Their own Android channel (heads-up by default); see [scope]. */
    val favorites: Map<String, String> = emptyMap(),
    /** Favorites are still announced in quiet hours' "No notifications" mode. */
    val favoritesBreakQuiet: Boolean = false,
    /** Categories that hold back a go-live notification, one per line (e.g. Just Chatting). */
    val skipCategories: String = "",
    /** Minutes after a channel's go-live notification in which it isn't announced again (stream restarts); 0 = off. */
    val cooldownMinutes: Int = 0,
) {
    val skipCategoryList: List<String>
        get() = skipCategories.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    companion object {
        val COOLDOWNS = listOf(0, 60, 180, 360)
        val INTERVALS = listOf(15, 30, 60, 120)
        /** Half-hourly: half the wake-ups of the 15-minute minimum, still timely enough for most. */
        const val DEFAULT_INTERVAL = 30
    }
}

/** Quiet-hours arithmetic, on minutes after midnight. */
object QuietHours {
    /** Whether [minuteOfDay] is in [start, end); a window past midnight (22:00-07:00) wraps. Equal ends = never. */
    fun contains(start: Int, end: Int, minuteOfDay: Int): Boolean = when {
        start == end -> false
        start < end -> minuteOfDay in start until end
        else -> minuteOfDay >= start || minuteOfDay < end
    }

    fun format(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
}

/** Quiet hours are on and [now] is in them. */
fun NotifyPrefs.inQuietHours(now: Calendar = Calendar.getInstance()): Boolean =
    quietMode != QuietMode.Off && QuietHours.contains(quietStart, quietEnd, now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))

/** The app may post notifications (Android 13 and later ask the user). */
fun canPostNotifications(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** Go-live notification timing: how often to check, quiet hours, muted channels. Own DataStore ("notifications"). */
@Singleton
class NotificationPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val intervalKey = intPreferencesKey("interval_minutes")
    private val quietModeKey = stringPreferencesKey("quiet_mode")
    private val quietStartKey = intPreferencesKey("quiet_start")
    private val quietEndKey = intPreferencesKey("quiet_end")
    private val mutedKey = stringSetPreferencesKey("muted") // "id:login"
    private val scopeKey = stringPreferencesKey("scope")
    private val favoritesKey = stringSetPreferencesKey("favorites") // "id:login"
    private val favoritesBreakQuietKey = booleanPreferencesKey("favorites_break_quiet")
    private val skipCategoriesKey = stringPreferencesKey("skip_categories")
    private val cooldownKey = intPreferencesKey("cooldown_minutes")
    private val notifiedKey = stringSetPreferencesKey("notified") // "id:epochMillis" of the last go-live notification
    private val knownLiveOwnerKey = stringPreferencesKey("known_live_owner")

    val prefs: Flow<NotifyPrefs> = context.notificationPrefs.data.map { p ->
        val d = NotifyPrefs()
        NotifyPrefs(
            intervalMinutes = (p[intervalKey] ?: d.intervalMinutes).let { if (it in NotifyPrefs.INTERVALS) it else d.intervalMinutes },
            quietMode = p[quietModeKey]?.let { m -> QuietMode.entries.firstOrNull { it.name == m } } ?: d.quietMode,
            quietStart = (p[quietStartKey] ?: d.quietStart).coerceIn(0, 24 * 60 - 1),
            quietEnd = (p[quietEndKey] ?: d.quietEnd).coerceIn(0, 24 * 60 - 1),
            muted = p[mutedKey].orEmpty().associate { it.substringBefore(':') to it.substringAfter(':') },
            scope = p[scopeKey]?.let { m -> NotifyScope.entries.firstOrNull { it.name == m } } ?: d.scope,
            favorites = p[favoritesKey].orEmpty().associate { it.substringBefore(':') to it.substringAfter(':') },
            favoritesBreakQuiet = p[favoritesBreakQuietKey] ?: d.favoritesBreakQuiet,
            skipCategories = p[skipCategoriesKey] ?: d.skipCategories,
            cooldownMinutes = (p[cooldownKey] ?: d.cooldownMinutes).let { if (it in NotifyPrefs.COOLDOWNS) it else d.cooldownMinutes },
        )
    }.distinctUntilChanged()

    suspend fun current(): NotifyPrefs = prefs.first()

    suspend fun setInterval(minutes: Int) = context.notificationPrefs.edit { it[intervalKey] = minutes }
    suspend fun setQuietMode(mode: QuietMode) = context.notificationPrefs.edit { it[quietModeKey] = mode.name }
    suspend fun setQuietStart(minute: Int) = context.notificationPrefs.edit { it[quietStartKey] = minute }
    suspend fun setQuietEnd(minute: Int) = context.notificationPrefs.edit { it[quietEndKey] = minute }

    suspend fun setMuted(channelId: String, login: String, muted: Boolean) = context.notificationPrefs.edit { p ->
        val others = p[mutedKey].orEmpty().filterNot { it.substringBefore(':') == channelId }.toSet()
        p[mutedKey] = if (muted) others + "$channelId:$login" else others
    }

    suspend fun setScope(scope: NotifyScope) = context.notificationPrefs.edit { it[scopeKey] = scope.name }
    suspend fun setFavoritesBreakQuiet(on: Boolean) = context.notificationPrefs.edit { it[favoritesBreakQuietKey] = on }
    suspend fun setSkipCategories(text: String) = context.notificationPrefs.edit { it[skipCategoriesKey] = text }
    suspend fun setCooldown(minutes: Int) = context.notificationPrefs.edit { it[cooldownKey] = minutes }

    suspend fun setFavorite(channelId: String, login: String, favorite: Boolean) = context.notificationPrefs.edit { p ->
        val others = p[favoritesKey].orEmpty().filterNot { it.substringBefore(':') == channelId }.toSet()
        p[favoritesKey] = if (favorite) others + "$channelId:$login" else others
    }

    /**
     * Whose live channels the go-live check remembered last (SettingsStore.knownLive): a user ID, or [GUEST_OWNER]
     * without an account. Null until a check first notes it (installs from before it was kept).
     */
    suspend fun knownLiveOwner(): String? = context.notificationPrefs.data.first()[knownLiveOwnerKey]

    suspend fun setKnownLiveOwner(owner: String) = context.notificationPrefs.edit { it[knownLiveOwnerKey] = owner }

    /** When each channel was last announced going live (epoch millis), for [NotifyPrefs.cooldownMinutes]. */
    suspend fun lastNotified(): Map<String, Long> = context.notificationPrefs.data.first()[notifiedKey].orEmpty()
        .mapNotNull { e -> e.substringAfter(':').toLongOrNull()?.let { e.substringBefore(':') to it } }.toMap()

    /** Records [channelIds] as announced at [nowMillis]; entries older than a day are dropped. */
    suspend fun recordNotified(channelIds: Collection<String>, nowMillis: Long) = context.notificationPrefs.edit { p ->
        val keep = p[notifiedKey].orEmpty().filter { e ->
            e.substringBefore(':') !in channelIds &&
                (e.substringAfter(':').toLongOrNull() ?: 0L) > nowMillis - 24 * 60 * 60 * 1000L
        }
        p[notifiedKey] = (keep + channelIds.map { "$it:$nowMillis" }).toSet()
    }

    companion object {
        /** [knownLiveOwner] while nobody is logged in (saved channels only). */
        const val GUEST_OWNER = "guest"
    }
}

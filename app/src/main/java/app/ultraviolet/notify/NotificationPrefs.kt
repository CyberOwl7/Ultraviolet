package app.ultraviolet.notify

import android.content.Context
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

data class NotifyPrefs(
    /** Minutes between checks; WorkManager's minimum for periodic work is 15. */
    val intervalMinutes: Int = DEFAULT_INTERVAL,
    val quietMode: QuietMode = QuietMode.Off,
    /** Minutes after midnight, local time. */
    val quietStart: Int = 22 * 60,
    val quietEnd: Int = 7 * 60,
    /** Channels that never notify: id -> login. */
    val muted: Map<String, String> = emptyMap(),
) {
    companion object {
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

/** Go-live notification timing: how often to check, quiet hours, muted channels. Own DataStore ("notifications"). */
@Singleton
class NotificationPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val intervalKey = intPreferencesKey("interval_minutes")
    private val quietModeKey = stringPreferencesKey("quiet_mode")
    private val quietStartKey = intPreferencesKey("quiet_start")
    private val quietEndKey = intPreferencesKey("quiet_end")
    private val mutedKey = stringSetPreferencesKey("muted") // "id:login"

    val prefs: Flow<NotifyPrefs> = context.notificationPrefs.data.map { p ->
        val d = NotifyPrefs()
        NotifyPrefs(
            intervalMinutes = (p[intervalKey] ?: d.intervalMinutes).let { if (it in NotifyPrefs.INTERVALS) it else d.intervalMinutes },
            quietMode = p[quietModeKey]?.let { m -> QuietMode.entries.firstOrNull { it.name == m } } ?: d.quietMode,
            quietStart = (p[quietStartKey] ?: d.quietStart).coerceIn(0, 24 * 60 - 1),
            quietEnd = (p[quietEndKey] ?: d.quietEnd).coerceIn(0, 24 * 60 - 1),
            muted = p[mutedKey].orEmpty().associate { it.substringBefore(':') to it.substringAfter(':') },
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
}

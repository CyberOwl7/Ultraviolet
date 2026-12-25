package app.ultraviolet.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dateTimeSettings by guardedDataStore("date_time")

/** 12 or 24 hours: the phone's (Android's setting), or always one of them. */
enum class TimeFormat { System, H24, H12 }

/** How dates are written: the language's way, or one fixed order. */
enum class DateOrder { System, Iso, DayMonthYear, MonthDayYear }

data class DateTimePrefs(val time: TimeFormat = TimeFormat.System, val date: DateOrder = DateOrder.System)

/**
 * The app's date and time formats (Settings › Appearance › Date and time), over the language's own. Read by
 * [AppDateTime] everywhere a time is shown; kept in Compose state there, so a change shows at once.
 */
@Singleton
class DateTimeSettings @Inject constructor(@ApplicationContext private val context: Context, @AppScope scope: CoroutineScope) {
    private val timeKey = stringPreferencesKey("time")
    private val dateKey = stringPreferencesKey("date")

    val prefs: Flow<DateTimePrefs> = context.dateTimeSettings.data.map { p ->
        DateTimePrefs(time = enumOr(p[timeKey], TimeFormat.System), date = enumOr(p[dateKey], DateOrder.System))
    }.distinctUntilChanged()

    init {
        scope.launch { prefs.collect { p -> withContext(Dispatchers.Main) { AppDateTime.prefs = p } } }
    }

    suspend fun setTime(f: TimeFormat) = context.dateTimeSettings.edit { it[timeKey] = f.name }
    suspend fun setDate(d: DateOrder) = context.dateTimeSettings.edit { it[dateKey] = d.name }
}

/** Formatting with the user's choices ([DateTimeSettings]); the language's formats where they chose "System". */
object AppDateTime {
    var prefs by mutableStateOf(DateTimePrefs())

    fun is24Hour(context: Context): Boolean = when (prefs.time) {
        TimeFormat.System -> android.text.format.DateFormat.is24HourFormat(context)
        TimeFormat.H24 -> true
        TimeFormat.H12 -> false
    }

    /** "14:05" / "2:05 PM", with seconds when asked. Pure but for the phone's 12/24-hour setting. */
    fun timePattern(h24: Boolean, seconds: Boolean): String = when {
        h24 && seconds -> "HH:mm:ss"
        h24 -> "HH:mm"
        seconds -> "h:mm:ss a"
        else -> "h:mm a"
    }

    /** A short date for chat lines ("28 Nov", in [locale]'s way where that isn't English; "2026-11-28", "28/11", "11/28"). */
    fun shortDatePattern(order: DateOrder, locale: Locale = Locale.getDefault()): String = when (order) {
        DateOrder.System -> if (locale.language == "en") "d MMM" else android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")
        DateOrder.Iso -> "yyyy-MM-dd"
        DateOrder.DayMonthYear -> "dd/MM"
        DateOrder.MonthDayYear -> "MM/dd"
    }

    /** A full date, or null for the language's own. Pure. */
    fun datePattern(order: DateOrder): String? = when (order) {
        DateOrder.System -> null
        DateOrder.Iso -> "yyyy-MM-dd"
        DateOrder.DayMonthYear -> "dd/MM/yyyy"
        DateOrder.MonthDayYear -> "MM/dd/yyyy"
    }

    // Formatters are immutable; build each once per language and time zone instead of per list item.
    private val formatters = ConcurrentHashMap<Triple<String, Locale, ZoneId>, DateTimeFormatter>()

    private fun cached(key: String, make: (Locale) -> DateTimeFormatter): DateTimeFormatter {
        val locale = Locale.getDefault()
        val zone = ZoneId.systemDefault()
        return formatters.getOrPut(Triple(key, locale, zone)) { make(locale).withZone(zone) }
    }

    private fun format(pattern: String, millis: Long): String =
        cached(pattern) { DateTimeFormatter.ofPattern(pattern, it) }.format(Instant.ofEpochMilli(millis))

    private fun localizedDate(millis: Long): String =
        cached("\u0000date") { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(it) }.format(Instant.ofEpochMilli(millis))

    fun time(context: Context, millis: Long, seconds: Boolean = false): String = format(timePattern(is24Hour(context), seconds), millis)

    /** Weekday and date ("Sat, 28 Nov" in the language's way, or the chosen order with the weekday). */
    fun dayAndDate(context: Context, millis: Long): String {
        val pattern = datePattern(prefs.date)
        if (pattern == null) {
            return android.text.format.DateUtils.formatDateTime(
                context, millis,
                android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY or android.text.format.DateUtils.FORMAT_ABBREV_WEEKDAY or
                    android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_MONTH,
            )
        }
        return format("EEE ${shortDatePattern(prefs.date)}", millis)
    }

    /** The date with the year ("28 Nov 2026" in the language's way, or the chosen order). */
    fun date(millis: Long): String =
        datePattern(prefs.date)?.let { format(it, millis) }
            ?: localizedDate(millis)

    /** Date and time in full (a message's details). */
    fun full(context: Context, millis: Long): String {
        val pattern = datePattern(prefs.date)
            ?: return if (prefs.time == TimeFormat.System) {
                cached("\u0000datetime") { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(it) }.format(Instant.ofEpochMilli(millis))
            } else {
                localizedDate(millis) + " " + time(context, millis, seconds = true)
            }
        return format("$pattern ${timePattern(is24Hour(context), seconds = true)}", millis)
    }
}

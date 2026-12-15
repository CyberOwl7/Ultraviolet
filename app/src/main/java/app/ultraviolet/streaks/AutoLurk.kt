package app.ultraviolet.streaks

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.autoLurkStore by preferencesDataStore("auto_lurk")

/** The opt-in background lurk for watch streaks: on/off and how long one lurk lasts. */
data class AutoLurkPrefs(val enabled: Boolean = false, val minutes: Int = AutoLurk.DEFAULT_MINUTES)

/** Why a background lurk doesn't start now (null from [AutoLurk.blocked]: it may). */
enum class LurkBlock { Off, NoExemption, AppInUse, AlreadyLurking, BatteryLow, PowerSave, Network }

/**
 * Settings and rules of the background lurk (see BackgroundLurk). A setting, not account data: logging out keeps it
 * (the channels picked for reminders go, so nothing is lurked).
 */
@Singleton
class AutoLurk @Inject constructor(@ApplicationContext private val context: Context) {
    private val enabledKey = booleanPreferencesKey("enabled")
    private val minutesKey = intPreferencesKey("minutes")

    val prefs: Flow<AutoLurkPrefs> = context.autoLurkStore.data.map {
        AutoLurkPrefs(it[enabledKey] ?: false, it[minutesKey]?.takeIf { m -> m in MINUTES } ?: DEFAULT_MINUTES)
    }

    suspend fun current(): AutoLurkPrefs = prefs.first()

    suspend fun setEnabled(on: Boolean) = context.autoLurkStore.edit { it[enabledKey] = on }

    suspend fun setMinutes(minutes: Int) = context.autoLurkStore.edit { it[minutesKey] = minutes }

    /**
     * Whether Android lets the app start playback (a media foreground service) from the background. From Android 12
     * on, only with one of the documented exemptions; the one that fits here is the user turning battery
     * optimisation off for the app. Before Android 12 it was allowed.
     */
    fun exempt(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Android's battery saver is on. */
    fun powerSave(): Boolean = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    /** Below [LOW_BATTERY_PERCENT] and not charging. */
    fun batteryLow(): Boolean {
        val bm = context.getSystemService(BatteryManager::class.java) ?: return false
        val percent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return !bm.isCharging && percent in 0 until LOW_BATTERY_PERCENT
    }

    companion object {
        val MINUTES = listOf(15, 20, 30, 60)
        const val DEFAULT_MINUTES = 20

        /** Below this (and not charging) the battery counts as low, like WorkManager's "battery not low". */
        const val LOW_BATTERY_PERCENT = 20

        /** The first reason not to lurk now, in the order the user can do something about them; null = go. */
        fun blocked(
            enabled: Boolean,
            exempt: Boolean,
            appInUse: Boolean,
            alreadyLurking: Boolean,
            batteryLow: Boolean,
            powerSave: Boolean,
            networkAllowed: Boolean,
        ): LurkBlock? = when {
            !enabled -> LurkBlock.Off
            !exempt -> LurkBlock.NoExemption
            appInUse -> LurkBlock.AppInUse
            alreadyLurking -> LurkBlock.AlreadyLurking
            batteryLow -> LurkBlock.BatteryLow
            powerSave -> LurkBlock.PowerSave
            !networkAllowed -> LurkBlock.Network
            else -> null
        }

        /**
         * The system dialog asking to exclude the app from battery optimisation (needs the
         * REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission: fine for an app distributed outside Google Play; Play only
         * allows it for a few kinds of apps, see docs/FEATURES.md "Auto-lurk"). [fallback] is Android's list of apps
         * instead, for phones without the dialog.
         */
        @SuppressLint("BatteryLife") // Opt-in, explained first: the only documented way to start playback from the background.
        fun exemptionRequest(context: Context): Intent =
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())

        fun exemptionSettings(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }
}

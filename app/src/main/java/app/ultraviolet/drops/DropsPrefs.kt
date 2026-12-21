package app.ultraviolet.drops

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dropsStore by preferencesDataStore("drops")

/** How drops are handled (the Drops window's switches). */
data class DropsSettings(
    /** Claim an earned drop as soon as Twitch says it's ready. */
    val autoClaim: Boolean = true,
    /** A phone notification when a drop is ready or claimed (quiet hours apply). */
    val notify: Boolean = true,
    /** A line in the chat of the channel it was earned in. */
    val chatNotices: Boolean = true,
    /**
     * Farm drops: while auto-lurk is on and a lane is free, the background lurk plays a channel that earns a drop of
     * a campaign in progress (DropFarm).
     */
    val farm: Boolean = false,
    /** Ask to link a game account when a campaign's drops can't be claimed without it. */
    val linkReminders: Boolean = true,
    /** The progress bar stays on the player instead of popping up for a moment. */
    val keepBar: Boolean = false,
    /** How long the progress bar shows when it pops up. */
    val popupSeconds: Int = 3,
)

@Singleton
class DropsPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val autoClaimKey = booleanPreferencesKey("auto_claim")
    private val notifyKey = booleanPreferencesKey("notify")
    private val chatKey = booleanPreferencesKey("chat_notices")
    private val farmKey = booleanPreferencesKey("farm")
    private val linkRemindersKey = booleanPreferencesKey("link_reminders")
    private val keepBarKey = booleanPreferencesKey("keep_bar")
    private val popupSecondsKey = intPreferencesKey("popup_seconds")
    private val hiddenKey = stringSetPreferencesKey("hidden_unlinked")

    val settings: Flow<DropsSettings> = context.dropsStore.data.map { p ->
        val d = DropsSettings()
        DropsSettings(
            p[autoClaimKey] ?: d.autoClaim, p[notifyKey] ?: d.notify, p[chatKey] ?: d.chatNotices, p[farmKey] ?: d.farm,
            p[linkRemindersKey] ?: d.linkReminders, p[keepBarKey] ?: d.keepBar, p[popupSecondsKey] ?: d.popupSeconds,
        )
    }.distinctUntilChanged()

    suspend fun current(): DropsSettings = settings.first()

    suspend fun setAutoClaim(on: Boolean) = context.dropsStore.edit { it[autoClaimKey] = on }
    suspend fun setNotify(on: Boolean) = context.dropsStore.edit { it[notifyKey] = on }
    suspend fun setChatNotices(on: Boolean) = context.dropsStore.edit { it[chatKey] = on }
    suspend fun setFarm(on: Boolean) = context.dropsStore.edit { it[farmKey] = on }
    suspend fun setLinkReminders(on: Boolean) = context.dropsStore.edit { it[linkRemindersKey] = on }
    suspend fun setKeepBar(on: Boolean) = context.dropsStore.edit { it[keepBarKey] = on }
    suspend fun setPopupSeconds(seconds: Int) = context.dropsStore.edit { it[popupSecondsKey] = seconds }

    /** Campaigns (IDs) the viewer chose not to see while their game account isn't linked. */
    val hidden: Flow<Set<String>> = context.dropsStore.data.map { it[hiddenKey].orEmpty() }.distinctUntilChanged()

    suspend fun hide(campaignId: String) = context.dropsStore.edit { it[hiddenKey] = it[hiddenKey].orEmpty() + campaignId }
    suspend fun showHidden() = context.dropsStore.edit { it.remove(hiddenKey) }
}

package app.ultraviolet.onboarding

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.onboardingPrefs by preferencesDataStore("onboarding")

/** The first-run intro and the tips at the end of lists. Own DataStore ("onboarding"). */
@Singleton
class OnboardingPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val introDoneKey = booleanPreferencesKey("intro_done")
    private val tipsOnKey = booleanPreferencesKey("tips_on")
    private val nextTipKey = intPreferencesKey("next_tip")

    /**
     * Whether the intro is due at this start: not yet seen on a fresh install (Tips.showIntro). An app that was
     * already in use before the intro existed is marked as having seen it.
     */
    suspend fun introDue(): Boolean {
        val done = context.onboardingPrefs.data.first()[introDoneKey]
        if (done != null) return !done
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val show = Tips.showIntro(null, info?.firstInstallTime ?: 0L, info?.lastUpdateTime ?: 0L)
        if (!show) setIntroDone(true)
        return show
    }

    suspend fun setIntroDone(done: Boolean) = context.onboardingPrefs.edit { it[introDoneKey] = done }

    /** Tips at the end of the start screen's lists (default: on). */
    val tipsOn: Flow<Boolean> = context.onboardingPrefs.data.map { it[tipsOnKey] ?: true }.distinctUntilChanged()

    suspend fun setTipsOn(on: Boolean) = context.onboardingPrefs.edit { it[tipsOnKey] = on }

    /** The tip to show now; moves on by one with each call, so every app start shows the next one. */
    suspend fun takeTip(): Int {
        var taken = 0
        context.onboardingPrefs.edit {
            taken = it[nextTipKey] ?: 0
            it[nextTipKey] = Tips.next(taken)
        }
        return taken
    }
}

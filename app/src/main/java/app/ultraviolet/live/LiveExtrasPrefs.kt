package app.ultraviolet.live

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.liveExtrasStore by guardedDataStore("live_extras")

/** Settings › Live events › Follow raids, and Settings › Chat › Clip previews. */
@Singleton
class LiveExtrasPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val followRaidsKey = booleanPreferencesKey("follow_raids")
    private val clipPreviewsKey = booleanPreferencesKey("clip_previews")

    /** Go along with a raid by itself, in the app and while lurking. On until the user turns it off. */
    val followRaids: Flow<Boolean> = context.liveExtrasStore.data.map { it[followRaidsKey] ?: true }.distinctUntilChanged()

    /** A small card (thumbnail, title, length, who clipped it) under chat messages with a clip link. On by default. */
    val clipPreviews: Flow<Boolean> = context.liveExtrasStore.data.map { it[clipPreviewsKey] ?: true }.distinctUntilChanged()

    suspend fun setFollowRaids(on: Boolean) {
        context.liveExtrasStore.edit { it[followRaidsKey] = on }
    }

    suspend fun setClipPreviews(on: Boolean) {
        context.liveExtrasStore.edit { it[clipPreviewsKey] = on }
    }
}

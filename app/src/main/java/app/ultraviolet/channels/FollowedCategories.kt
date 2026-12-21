package app.ultraviolet.channels

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.followedCategoriesStore by preferencesDataStore("followed_categories")

/** A category pinned to the Following page. */
@Serializable
data class FollowedCategory(val id: String, val name: String)

/**
 * Categories followed in the app (Twitch has no API for following categories): pinned to a row on the Following
 * page, in the order they were followed. Kept on the phone. Alerts for them go through StreamAlerts' categories.
 */
@Singleton
class FollowedCategories @Inject constructor(@ApplicationContext private val context: Context) {
    private val key = stringPreferencesKey("list")
    private val json = Json { ignoreUnknownKeys = true }

    val list: Flow<List<FollowedCategory>> = context.followedCategoriesStore.data.map { decode(it[key]) }.distinctUntilChanged()

    suspend fun set(category: FollowedCategory, followed: Boolean) {
        context.followedCategoriesStore.edit { p ->
            val now = decode(p[key]).filter { it.id != category.id }
            p[key] = json.encodeToString(if (followed) now + category else now)
        }
    }

    private fun decode(text: String?): List<FollowedCategory> =
        text?.let { runCatching { json.decodeFromString<List<FollowedCategory>>(it) }.getOrNull() }.orEmpty()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface FollowedCategoriesEntryPoint {
    fun followedCategories(): FollowedCategories
    fun streamAlerts(): app.ultraviolet.notify.StreamAlerts
}

@Composable
fun rememberFollowedCategories(): FollowedCategoriesEntryPoint {
    val context = LocalContext.current.applicationContext
    return remember(context) { EntryPointAccessors.fromApplication(context, FollowedCategoriesEntryPoint::class.java) }
}

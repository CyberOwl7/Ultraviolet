package app.ultraviolet.channels

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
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
class FollowedCategories @Inject constructor(@ApplicationContext context: Context) {
    private val stored = StoredList(context.followedCategoriesStore, "list", FollowedCategory.serializer())

    val list: Flow<List<FollowedCategory>> = stored.items

    suspend fun set(category: FollowedCategory, followed: Boolean) = stored.edit { list ->
        val others = list.filter { it.id != category.id }
        if (followed) others + category else others
    }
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

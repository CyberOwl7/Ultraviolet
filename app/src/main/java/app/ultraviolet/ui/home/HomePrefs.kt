package app.ultraviolet.ui.home

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.settings.enumOr
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.homePrefs by guardedDataStore("home")

/** The start screen's settings, and the cached answer to "show the Moderation tab?". Own DataStore ("home"). */
@Singleton
class HomePrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val barTopKey = booleanPreferencesKey("nav_bar_top")
    private val barLabelsKey = booleanPreferencesKey("nav_bar_labels")
    private val modUserKey = stringPreferencesKey("mod_tab_user")
    private val modVisibleKey = booleanPreferencesKey("mod_tab_visible")
    private val modCheckedKey = longPreferencesKey("mod_tab_checked_at")
    private val modAnyTimeCachedKey = booleanPreferencesKey("mod_tab_cached_any_time")
    private val modAnyTimeKey = booleanPreferencesKey("mod_tab_any_time")
    private val avatarCornerKey = stringPreferencesKey("card_avatar_corner")
    private val swipeSplitKey = floatPreferencesKey("swipe_split")
    // A new key: "swipe_swap" flipped the old fixed layout (pages on top); the zones now follow the tab bar instead.
    private val swipeInvertKey = booleanPreferencesKey("swipe_invert")
    private val quickFiltersKey = stringPreferencesKey("quick_filters")
    private val liveSortKey = stringPreferencesKey("following_live_sort")
    private val offlineSortKey = stringPreferencesKey("following_offline_sort")
    private val groupingKey = stringPreferencesKey("following_grouping")

    /** The floating tab bar at the top instead of the bottom (default: bottom, in reach of the thumb). */
    val navBarAtTop: Flow<Boolean> = context.homePrefs.data.map { it[barTopKey] ?: false }.distinctUntilChanged()

    suspend fun setNavBarAtTop(top: Boolean) = context.homePrefs.edit { it[barTopKey] = top }

    /** The tab bar shows the tabs' names (default: icons only; new installs start with names, see [startWithNavBarLabels]). */
    val navBarLabels: Flow<Boolean> = context.homePrefs.data.map { it[barLabelsKey] ?: false }.distinctUntilChanged()

    suspend fun setNavBarLabels(on: Boolean) = context.homePrefs.edit { it[barLabelsKey] = on }

    /** A new install: names on, unless that was already chosen. */
    suspend fun startWithNavBarLabels() = context.homePrefs.edit { if (barLabelsKey !in it) it[barLabelsKey] = true }

    /** Browse's quick filter tags, in the user's order (QuickFilters.DEFAULTS until changed). */
    val quickFilters: Flow<List<String>> = context.homePrefs.data.map { QuickFilters.parse(it[quickFiltersKey]) }.distinctUntilChanged()

    /** Changes the quick filters with [change] (atomically); null brings the defaults back. */
    suspend fun updateQuickFilters(change: ((List<String>) -> List<String>)?) = context.homePrefs.edit { p ->
        if (change == null) p.remove(quickFiltersKey) else p[quickFiltersKey] = QuickFilters.encode(change(QuickFilters.parse(p[quickFiltersKey])))
    }

    /** How the Following page is sorted and grouped (default: live by viewers, offline by last live, no headers). */
    val followingOrder: Flow<FollowingOrder> = context.homePrefs.data.map {
        FollowingOrder(
            live = enumOr(it[liveSortKey], LiveSort.MostViewers),
            offline = enumOr(it[offlineSortKey], OfflineSort.LastLive),
            grouping = enumOr(it[groupingKey], FollowingGrouping.None),
        )
    }.distinctUntilChanged()

    suspend fun setFollowingOrder(order: FollowingOrder) = context.homePrefs.edit {
        it[liveSortKey] = order.live.name
        it[offlineSortKey] = order.offline.name
        it[groupingKey] = order.grouping.name
    }

    /** Where stream cards show the channel's avatar on the preview (default: bottom left). */
    val avatarCorner: Flow<AvatarCorner> = context.homePrefs.data
        .map { enumOr(it[avatarCornerKey], AvatarCorner.BottomStart) }
        .distinctUntilChanged()

    suspend fun setAvatarCorner(corner: AvatarCorner) = context.homePrefs.edit { it[avatarCornerKey] = corner.name }

    /** How the start screen's swipe area is split between pages and categories (see [SwipeZones]). */
    val swipeZones: Flow<SwipeZones> = context.homePrefs.data
        .map { SwipeZones(SwipeZones.clampSplit(it[swipeSplitKey] ?: SwipeZones.DEFAULT_SPLIT), it[swipeInvertKey] ?: false) }
        .distinctUntilChanged()

    suspend fun setSwipeSplit(split: Float) = context.homePrefs.edit { it[swipeSplitKey] = SwipeZones.clampSplit(split) }
    suspend fun setSwipeInverted(inverted: Boolean) = context.homePrefs.edit { it[swipeInvertKey] = inverted }

    /** Show the Mod tab for any channel the user moderates, however long since it was live (default: 30 days). */
    val modTabAnyTime: Flow<Boolean> = context.homePrefs.data.map { it[modAnyTimeKey] ?: false }.distinctUntilChanged()

    suspend fun setModTabAnyTime(anyTime: Boolean) = context.homePrefs.edit { it[modAnyTimeKey] = anyTime }

    /** [anyTime]: the answer was worked out with [modTabAnyTime] on; switching it needs a new check. */
    data class ModTabCache(val userId: String, val visible: Boolean, val checkedAtMs: Long, val anyTime: Boolean = false)

    suspend fun modTabCache(): ModTabCache? {
        val p = context.homePrefs.data.first()
        return ModTabCache(p[modUserKey] ?: return null, p[modVisibleKey] ?: false, p[modCheckedKey] ?: 0L, p[modAnyTimeCachedKey] ?: false)
    }

    suspend fun setModTabCache(cache: ModTabCache) = context.homePrefs.edit {
        it[modUserKey] = cache.userId
        it[modVisibleKey] = cache.visible
        it[modCheckedKey] = cache.checkedAtMs
        it[modAnyTimeCachedKey] = cache.anyTime
    }

    suspend fun clearModTabCache() = context.homePrefs.edit {
        it.remove(modUserKey)
        it.remove(modVisibleKey)
        it.remove(modCheckedKey)
        it.remove(modAnyTimeCachedKey)
    }
}

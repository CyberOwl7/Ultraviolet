package app.ultraviolet.ui.home

import app.ultraviolet.channels.ChannelGroup
import app.ultraviolet.ui.common.epochMillis

/** The order of the live channels on the Following page. */
enum class LiveSort { MostViewers, FewestViewers, JustStarted, LiveLongest, MostWatched, Name, Category }

/** The order of the offline channels. */
enum class OfflineSort { LastLive, MostWatched, Name }

/** What the channels are put under headers by. */
enum class FollowingGrouping { None, Groups, Category }

/** How the Following page is arranged; kept (HomePrefs). The defaults are the page as it was before there was a choice. */
data class FollowingOrder(
    val live: LiveSort = LiveSort.MostViewers,
    val offline: OfflineSort = OfflineSort.LastLive,
    val grouping: FollowingGrouping = FollowingGrouping.None,
)

/** What to show of the Following page; not kept, so no channel stays hidden because of a filter set days ago. */
data class FollowingFilter(
    /** In the name, title, category or a tag; each word somewhere. */
    val text: String = "",
    /** A [ChannelGroup]'s ID. */
    val group: String? = null,
    val categories: Set<String> = emptySet(),
    /** Twitch's language codes ("en"). */
    val languages: Set<String> = emptySet(),
) {
    /** How many things are picked in the sort and filter sheet. */
    val picked: Int get() = categories.size + languages.size
    val active: Boolean get() = activeOffline || picked > 0
    /** Offline channels have no category or language to pick by. */
    val activeOffline: Boolean get() = text.isNotBlank() || group != null
}

/** Channels under one header; [title] null: the ones that belong under none. */
data class FollowingPart<T>(val key: String, val title: String?, val items: List<T>)

/** A choice of a filter, and how many live channels it has. */
data class FilterChoice(val value: String, val count: Int)

/** Sorts, filters and groups a [FollowingFeed]. Pure. */
object FollowingView {
    /** [watched]: login -> seconds watched, for [LiveSort.MostWatched]. */
    fun live(
        feed: FollowingFeed,
        order: FollowingOrder,
        filter: FollowingFilter,
        groups: List<ChannelGroup>,
        watched: Map<String, Long>,
    ): List<FollowingPart<LiveEntry>> {
        val words = words(filter.text)
        val members = members(filter, groups)
        val shown = feed.live.filter { (s, _, _) ->
            (members == null || s.userId in members) &&
                (filter.categories.isEmpty() || s.gameName in filter.categories) &&
                (filter.languages.isEmpty() || s.language in filter.languages) &&
                matches(words, listOf(s.userName, s.userLogin, s.title, s.gameName) + s.tags)
        }
        val sorted = sortLive(shown, order.live, watched)
        return when (order.grouping) {
            FollowingGrouping.None -> whole(sorted)
            FollowingGrouping.Groups -> byGroup(sorted, groups, filter) { it.stream.userId }
            FollowingGrouping.Category -> sorted.filter { it.stream.gameName.isNotBlank() }.groupBy { it.stream.gameName }
                .map { (name, list) -> FollowingPart("category:$name", name, list) } +
                rest(sorted.filter { it.stream.gameName.isBlank() })
        }
    }

    /** As [live]; an offline channel has no category or language, so those neither hide nor group it. */
    fun offline(
        feed: FollowingFeed,
        order: FollowingOrder,
        filter: FollowingFilter,
        groups: List<ChannelGroup>,
        watched: Map<String, Long>,
    ): List<FollowingPart<OfflineEntry>> {
        val words = words(filter.text)
        val members = members(filter, groups)
        val shown = feed.offline.filter { (members == null || it.id in members) && matches(words, listOf(it.displayName, it.login)) }
        val sorted = when (order.offline) {
            OfflineSort.LastLive -> shown // as the feed comes
            OfflineSort.MostWatched -> shown.sortedByDescending { watched[it.login.lowercase()] ?: 0L }
            OfflineSort.Name -> shown.sortedBy { it.displayName.lowercase() }
        }
        return if (order.grouping == FollowingGrouping.Groups) byGroup(sorted, groups, filter) { it.id } else whole(sorted)
    }

    fun activity(list: List<ActivityItem>, filter: FollowingFilter, groups: List<ChannelGroup>): List<ActivityItem> {
        val members = members(filter, groups) ?: return list
        return list.filter { it.channelId in members }
    }

    /** The categories live now, most channels first; one that is [picked] stays to be unpicked when its last stream ended. */
    fun categories(feed: FollowingFeed, picked: Set<String>): List<FilterChoice> = choices(feed.live.map { it.stream.gameName }, picked)

    fun languages(feed: FollowingFeed, picked: Set<String>): List<FilterChoice> = choices(feed.live.map { it.stream.language }, picked)

    private fun choices(values: List<String>, picked: Set<String>): List<FilterChoice> {
        val counts = values.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
        return (counts.keys + picked).map { FilterChoice(it, counts[it] ?: 0) }
            .sortedWith(compareByDescending<FilterChoice> { it.count }.thenBy { it.value.lowercase() })
    }

    // Each sort is stable over the feed's own order (most viewers first), which settles what is equal.
    private fun sortLive(list: List<LiveEntry>, sort: LiveSort, watched: Map<String, Long>): List<LiveEntry> = when (sort) {
        LiveSort.MostViewers -> list
        LiveSort.FewestViewers -> list.sortedBy { it.stream.viewerCount }
        // A start that can't be read goes last either way.
        LiveSort.JustStarted -> list.map { it to (epochMillis(it.stream.startedAt) ?: Long.MIN_VALUE) }.sortedByDescending { it.second }.map { it.first }
        LiveSort.LiveLongest -> list.map { it to (epochMillis(it.stream.startedAt) ?: Long.MAX_VALUE) }.sortedBy { it.second }.map { it.first }
        LiveSort.MostWatched -> list.sortedByDescending { watched[it.stream.userLogin.lowercase()] ?: 0L }
        LiveSort.Name -> list.sortedBy { it.stream.userName.lowercase() }
        LiveSort.Category -> list.sortedWith(compareBy({ it.stream.gameName.isBlank() }, { it.stream.gameName.lowercase() }))
    }

    /**
     * Under the user's groups, in their order, then everything else. A channel shows once, in the first of its groups.
     * With one group picked there is nothing to tell apart.
     */
    private fun <T> byGroup(list: List<T>, groups: List<ChannelGroup>, filter: FollowingFilter, id: (T) -> String): List<FollowingPart<T>> {
        if (filter.group != null) return whole(list)
        val left = list.toMutableList()
        val parts = groups.mapNotNull { g ->
            val (inside, others) = left.partition { id(it) in g.members }
            left.clear()
            left += others
            inside.ifEmpty { null }?.let { FollowingPart("group:${g.id}", g.name, it) }
        }
        return parts + rest(left)
    }

    private fun <T> whole(list: List<T>) = rest(list)

    private fun <T> rest(list: List<T>): List<FollowingPart<T>> = if (list.isEmpty()) emptyList() else listOf(FollowingPart("rest", null, list))

    /** The channels of the picked group; null: no group picked, or one that was deleted since. */
    private fun members(filter: FollowingFilter, groups: List<ChannelGroup>): Set<String>? = groups.firstOrNull { it.id == filter.group }?.members

    private fun words(text: String): List<String> = text.lowercase().split(' ', '\n').filter { it.isNotEmpty() }

    private fun matches(words: List<String>, texts: List<String>): Boolean =
        words.all { w -> texts.any { it.contains(w, ignoreCase = true) } }
}

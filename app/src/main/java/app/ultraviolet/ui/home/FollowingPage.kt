package app.ultraviolet.ui.home

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.IconButton
import androidx.compose.runtime.LaunchedEffect
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.ultraviolet.notify.ScheduleReminders
import app.ultraviolet.notify.rememberScheduleReminders
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.ui.common.ChannelRow
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.listRow
import app.ultraviolet.ui.continuewatching.ContinueWatchingRow
import app.ultraviolet.ui.continuewatching.ContinueWatchingViewModel
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.onboarding.TipCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.outlined.NotificationAdd
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.widget.Toast
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.ui.settings.rememberNotificationSwitch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.SectionTitle
import app.ultraviolet.ui.common.channelPlaceholders
import app.ultraviolet.ui.common.streamPlaceholders
import app.ultraviolet.ui.common.relativeTime
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.common.rememberStreamGrid
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.follow.ChannelGroupsDialog
import app.ultraviolet.ui.follow.ChannelRef
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.common.StreamGrid
import app.ultraviolet.ui.common.ToTopEffect
import app.ultraviolet.ui.common.wideItem
import app.ultraviolet.ui.common.wideItems

/**
 * Followed (and saved) channels, one [section] at a time: [HomeSection.Live] as cards, [HomeSection.Offline] as rows
 * (most recently live first), [HomeSection.Activity] the upcoming scheduled streams.
 */
@Composable
fun FollowingPage(
    vm: FollowingPageViewModel,
    follow: FollowActionsViewModel,
    guest: Boolean,
    section: HomeSection,
    contentPadding: PaddingValues,
    openChannel: (String) -> Unit,
    onTag: (String) -> Unit,
    onUnfollowRequest: (ChannelRef) -> Unit,
    /** To the Browse page, from an empty list. */
    onBrowse: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val changes by follow.changes.collectAsStateWithLifecycle()
    // Offline channels and the activity list open the channel's page; live streams open the stream.
    val actions = LocalAppActions.current
    val openProfile = actions.openProfile
    var adding by rememberSaveable { mutableStateOf(false) }
    val feed = state.feed
    val pinch = rememberStreamGrid()
    val scroll = rememberLazyGridState()
    ToTopEffect(section, scroll)
    val categories by vm.followedCategories.collectAsStateWithLifecycle()
    val continueWatchingVm: ContinueWatchingViewModel = hiltViewModel()
    val continueWatching by continueWatchingVm.entries.collectAsStateWithLifecycle()
    val order by vm.order.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val watched by vm.watched.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf(false) }
    var editingGroups by rememberSaveable { mutableStateOf(false) }
    var finding by rememberSaveable { mutableStateOf(false) }
    // (Also open where the text was typed in another section.)
    val findOpen = finding || filter.text.isNotEmpty()
    val showAll = { finding = false; vm.setFilter { FollowingFilter() } }
    val liveParts = remember(feed, order, filter, groups, watched) { feed?.let { FollowingView.live(it, order, filter, groups, watched) }.orEmpty() }
    val offlineParts = remember(feed, order, filter, groups, watched) { feed?.let { FollowingView.offline(it, order, filter, groups, watched) }.orEmpty() }
    val activity = remember(state.activity, filter, groups) { state.activity?.let { FollowingView.activity(it, filter, groups) } }
    // Another order is read from its start.
    var orderShown by remember { mutableStateOf(order) }
    LaunchedEffect(order) {
        if (order != orderShown) scroll.scrollToItem(0)
        orderShown = order
    }
    // Saving a missed streak: its past broadcast, once found.
    val openVideo = actions.openVideo
    LaunchedEffect(state.openVideo) {
        state.openVideo?.let { route ->
            vm.videoOpened()
            openVideo(route)
        }
    }
    // Rows of offline channels; [prefix] keeps the keys apart where a channel is in two lists.
    val offlineRows: LazyGridScope.(List<OfflineEntry>, String) -> Unit = { channels, prefix ->
        wideItems(channels, key = { prefix + it.id }) { c ->
            OfflineRow(
                channel = c,
                followed = changes[c.id] ?: c.followed,
                follow = follow,
                onOpen = { openProfile(c.login) },
                onUnfollowRequest = onUnfollowRequest,
                streak = state.streaks[c.id],
                onSaveStreak = { vm.saveStreak(c.id, c.login, c.displayName, c.avatarUrl) },
                modifier = Modifier.animateItem(),
            )
        }
    }
    PullToRefreshBox(
        isRefreshing = state.refreshing && !state.firstLoad,
        onRefresh = { Thumbnails.refresh(); vm.refresh(force = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
        StreamGrid(pinch, contentPadding, scroll) {
            state.error?.let { error ->
                wideItem("error") { ErrorNote(error, onRetry = { vm.refresh(force = true) }, Modifier.animateItem()) }
            }
            // Always there, also while loading: a row that joined later would sit above the screen's top edge, unseen.
            val nothing = feed != null && feed.live.isEmpty() && feed.offline.isEmpty()
            if (!nothing && (section != HomeSection.Activity || groups.isNotEmpty())) {
                wideItem("bar") {
                    FollowingBar(
                        section, order, filter, groups, findOpen,
                        onCatchUp = actions.openCatchUp.takeIf { !guest && section == HomeSection.Live },
                        onSheet = { sheet = true },
                        onFind = { finding = !findOpen; if (!finding) vm.setFilter { it.copy(text = "") } },
                        onGroup = { id -> vm.setFilter { it.copy(group = id) } },
                        onEditGroups = { editingGroups = true },
                    )
                }
                if (findOpen && section != HomeSection.Activity) {
                    wideItem("find") {
                        FollowingFindField(
                            filter.text, focus = finding, offline = section == HomeSection.Offline,
                            onText = { text -> vm.setFilter { it.copy(text = text) } },
                            onClose = { finding = false; vm.setFilter { it.copy(text = "") } },
                        )
                    }
                }
            }
            when (section) {
                HomeSection.Offline -> {
                    if (feed?.offline?.isEmpty() == true) {
                        wideItem("offlineEmpty") { EmptyState(Icons.Default.History, null, stringResource(R.string.offline_empty)) }
                    } else if (feed != null && offlineParts.isEmpty()) {
                        wideItem("noneMatch") { FollowingNoneMatch(R.string.following_none_match_offline, showAll) }
                    } else if (feed != null && filter.activeOffline) {
                        wideItem("filterNote") { FollowingFilterNote(offlineParts.sumOf { it.items.size }, feed.offline.size, showAll) }
                    }
                    if (feed == null && state.error == null) channelPlaceholders()
                    offlineParts.forEach { part ->
                        if (offlineParts.size > 1 || part.title != null) partTitle(part)
                        offlineRows(part.items, "offline:")
                    }
                }
                HomeSection.Activity -> activityItems(state, activity, openProfile, onRetry = { vm.refresh(force = true) })
                else -> {
                    if (feed != null && feed.live.isEmpty() && feed.offline.isEmpty()) {
                        wideItem("noChannels") { NoChannels(guest, onBrowse, onAdd = { adding = true }, Modifier.animateItem()) }
                    } else if (feed != null && feed.live.isEmpty()) {
                        wideItem("nobodyLive") { NobodyLive(onBrowse, onAdd = { adding = true }, Modifier.animateItem()) }
                    }
                    if (feed != null && feed.live.isNotEmpty() && filter.active) {
                        if (liveParts.isEmpty()) {
                            wideItem("noneMatch") { FollowingNoneMatch(R.string.following_none_match_live, showAll) }
                        } else {
                            wideItem("filterNote") { FollowingFilterNote(liveParts.sumOf { it.items.size }, feed.live.size, showAll) }
                        }
                    }
                    // Categories followed in the app (category screen's pin). These rows are no part of what is looked for.
                    if (!guest && categories.isNotEmpty() && !filter.active) {
                        wideItem("followedCategories") { FollowedCategoriesRow(categories, Modifier.animateItem()) }
                    }
                    // Past broadcasts started and not finished (ui/continuewatching); takes no room when there are none.
                    if (continueWatching.isNotEmpty() && !filter.active) {
                        wideItem("continueWatching") {
                            ContinueWatchingRow(continueWatchingVm, Modifier.animateItem())
                        }
                    }
                    // Missed streaks Twitch still lets be saved: on top, where they're seen (also under Offline).
                    val missed = feed?.offline.orEmpty().filter {
                        val st = state.streaks[it.id]
                        st is StreakStatus.Missed || st is StreakStatus.Saving
                    }
                    if (missed.isNotEmpty() && !filter.active) {
                        wideItem("missedHeader") {
                            Text(
                                stringResource(R.string.streak_missed_header),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.animateItem(),
                            )
                        }
                        offlineRows(missed, "missed:")
                    }
                    if (feed == null && state.error == null) streamPlaceholders()
                    liveParts.forEach { part ->
                        if (liveParts.size > 1 || part.title != null) partTitle(part)
                        items(part.items, key = { it.stream.id }) { e ->
                            StreamCard(
                                modifier = Modifier.animateItem(),
                                stream = e.stream,
                                followed = changes[e.stream.userId] ?: e.followed,
                                saved = e.saved,
                                follow = follow,
                                onClick = { openChannel(e.stream.userLogin) },
                                onTag = onTag,
                                onUnfollowRequest = onUnfollowRequest,
                                streak = state.streaks[e.stream.userId],
                            )
                        }
                    }
                    // Adding channels saved on the phone: at the end of the list, out of the way.
                    if (feed != null) {
                        // (An empty page has the button with its others.)
                        if (feed.live.isNotEmpty()) {
                            wideItem("add") {
                                Box(Modifier.fillMaxWidth().animateItem(), contentAlignment = Alignment.Center) { AddChannelsButton(onAdd = { adding = true }) }
                            }
                        }
                        // A tip, last of all (ui/onboarding); nothing when tips are off.
                        wideItem("tip") { TipCard(guest, Modifier.animateItem()) }
                    }
                }
            }
        }
    }
    if (sheet && section != HomeSection.Activity) {
        FollowingSheet(
            section, order, filter, feed, hasGroups = groups.isNotEmpty(),
            onOrder = vm::setOrder,
            onFilter = { picked -> vm.setFilter { it.copy(categories = picked.categories, languages = picked.languages) } },
            onEditGroups = { sheet = false; editingGroups = true },
            onDismiss = { sheet = false },
        )
    }
    if (editingGroups) {
        val avatars by follow.avatarUrls.collectAsStateWithLifecycle()
        val channels = remember(feed, avatars) { feed?.channels(avatars).orEmpty() }
        ChannelGroupsDialog(channels, onDismiss = { editingGroups = false })
    }
    if (adding) AddChannelsDialog(onAdd = { vm.addSaved(it); adding = false }, onDismiss = { adding = false })
}

private fun LazyGridScope.partTitle(part: FollowingPart<*>) =
    wideItem("part:" + part.key) { FollowingPartTitle(part.title, part.items.size, Modifier.animateItem()) }

/** [list]: the activity as far as it fits the picked group. */
private fun LazyGridScope.activityItems(state: FollowingPageState, list: List<ActivityItem>?, openProfile: (String) -> Unit, onRetry: () -> Unit) {
    if (list == null) {
        when {
            state.error != null -> Unit // said above, with its own "Try again"
            state.activityFailed -> wideItem("activityFailed") { ErrorNote(stringResource(R.string.activity_failed), onRetry, Modifier.animateItem()) }
            else -> channelPlaceholders()
        }
        return
    }
    if (state.activityLoading) wideItem("activityLoading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    if (list.isEmpty()) {
        val text = if (state.activity.isNullOrEmpty()) R.string.home_activity_empty else R.string.following_none_match_activity
        wideItem("activityEmpty") { EmptyState(Icons.Default.EventBusy, null, stringResource(text)) }
    }
    // Day by day, each under its name.
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    list.groupBy { maxOf(Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate(), today) }.toSortedMap().forEach { (day, items) ->
        wideItem("day:$day") { DayTitle(day, today, items.first().at, Modifier.animateItem()) }
        wideItems(items, key = { "act:" + it.channelId + ":" + it.at + ":" + (it as? ActivityItem.Scheduled)?.title }) { a ->
            ActivityRow(a, onOpen = { openProfile(a.login) }, Modifier.animateItem())
        }
    }
    if (list.isNotEmpty()) wideItem("activityHint") { Hint(stringResource(R.string.activity_hint)) }
}

/** "Today", "Tomorrow" or the date over a day's streams; [at]: a time on that [day]. */
@Composable
private fun DayTitle(day: LocalDate, today: LocalDate, at: Long, modifier: Modifier = Modifier) {
    val title = when (day) {
        today -> stringResource(R.string.activity_today)
        today.plusDays(1) -> stringResource(R.string.activity_tomorrow)
        else -> AppDateTime.dayAndDate(LocalContext.current, at)
    }
    SectionTitle(title, modifier.padding(top = 4.dp))
}

@Composable
private fun ActivityRow(item: ActivityItem, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val now = rememberNow(periodMs = 30_000)
    // Settings › Appearance › Date and time (the phone's formats by default).
    fun date(ms: Long) = AppDateTime.dayAndDate(context, ms)
    fun time(ms: Long) = AppDateTime.time(context, ms)
    Row(
        modifier.listRow(onOpen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // (At least this wide, so the names line up; big text takes more.)
        Column(Modifier.widthIn(min = 64.dp).heightIn(min = 44.dp), verticalArrangement = Arrangement.Center) {
            // A stream that should be on, or a break that has begun, perhaps days ago: no time under "Today" for it.
            if (item.at <= now) {
                Text(stringResource(R.string.activity_now), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else if (item is ActivityItem.Scheduled && item.at - now <= STARTING_SOON_MS) {
                // Starting soon: how long until, too.
                Text(time(item.at), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text(stringResource(R.string.activity_in_minutes, ((item.at - now) / 60_000).coerceAtLeast(1)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            } else {
                Text(time(item.at), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = when (item) {
                is ActivityItem.Scheduled -> listOfNotNull(
                    item.title.ifBlank { null },
                    item.category.ifBlank { null },
                    stringResource(R.string.activity_recurring).takeIf { item.recurring },
                ).joinToString(" · ")
                is ActivityItem.Vacation -> stringResource(R.string.activity_vacation, date(item.until))
            }
            if (line.isNotEmpty()) {
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (item is ActivityItem.Scheduled && item.at > now) ScheduleReminderBell(item.channelId, item.login, item.name, item.at, item.title, item.segmentId)
    }
}

/** A stream counts as starting soon this long before its scheduled start. */
private const val STARTING_SOON_MS = 60 * 60_000L

/** "Remind me" for a scheduled stream: a notification when it's due to start (ScheduleReminders). */
@Composable
internal fun ScheduleReminderBell(channelId: String, login: String, name: String, at: Long, title: String, segmentId: String) {
    val reminders = rememberScheduleReminders()
    val keys by reminders.keys.collectAsStateWithLifecycle(emptySet())
    val on = ScheduleReminders.key(channelId, at) in keys
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Asked for on Android 13+: without notifications a reminder would show as set and never come.
    val toggle = rememberNotificationSwitch { set ->
        val possible = canPostNotifications(context)
        if (!on && !possible) Toast.makeText(context, R.string.schedule_reminder_not_allowed, Toast.LENGTH_LONG).show()
        scope.launch { reminders.set(channelId, login, name, at, title, set && possible, segmentId) }
    }
    IconButton(onClick = { toggle(!on) }) {
        Icon(
            if (on) Icons.Default.NotificationsActive else Icons.Outlined.NotificationAdd,
            stringResource(if (on) R.string.schedule_reminder_off else R.string.schedule_reminder_on),
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Nothing followed or saved yet: what the page is for, and where to start. */
@Composable
private fun NoChannels(guest: Boolean, onBrowse: () -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val logIn = LocalAppActions.current.logIn
    EmptyState(
        Icons.Default.FavoriteBorder,
        stringResource(R.string.start_empty_title),
        stringResource(if (guest) R.string.start_empty_text_guest else R.string.start_empty_text),
        modifier,
    ) {
        if (guest) {
            Button(onClick = logIn) { Text(stringResource(R.string.log_in)) }
            OutlinedButton(onClick = onBrowse) { Text(stringResource(R.string.start_browse)) }
        } else {
            Button(onClick = onBrowse) { Text(stringResource(R.string.start_browse)) }
        }
        AddChannelsButton(onAdd)
    }
}

/** There are channels, all of them offline. */
@Composable
private fun NobodyLive(onBrowse: () -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    EmptyState(
        Icons.Default.Bedtime,
        stringResource(R.string.start_nobody_live_title),
        stringResource(R.string.start_nobody_live_text),
        modifier,
    ) {
        Button(onClick = onBrowse) { Text(stringResource(R.string.start_browse)) }
        AddChannelsButton(onAdd)
    }
}

/** Adds channels saved on the phone (at the bottom of the live list). */
@Composable
private fun AddChannelsButton(onAdd: () -> Unit) {
    OutlinedButton(onClick = onAdd) {
        Icon(Icons.Default.Add, null, Modifier.padding(end = 6.dp).size(18.dp))
        Text(stringResource(R.string.saved_add))
    }
}

/** "Yesterday" -> "yesterday" inside a sentence; dates ("Dec 3") keep their capital. */
internal fun midSentence(time: String): String = if (time.any { it.isDigit() }) time else time.replaceFirstChar { it.lowercase() }

/** An offline channel; hold it (or ⋮) for the menu, as on the live cards. */
@Composable
private fun OfflineRow(
    channel: OfflineEntry,
    followed: Boolean,
    follow: FollowActionsViewModel,
    onOpen: () -> Unit,
    onUnfollowRequest: (ChannelRef) -> Unit,
    streak: StreakStatus?,
    onSaveStreak: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val menu = remember { mutableStateOf(false) }
    val seen = channel.lastLive.takeIf { it > 0 }?.let { stringResource(R.string.offline_seen, midSentence(relativeTime(it))) }
    ChannelRow(
        name = channel.displayName,
        line = listOfNotNull(
            seen ?: stringResource(R.string.offline_short),
            stringResource(R.string.nav_saved_short).takeIf { channel.saved },
        ).joinToString(" · "),
        avatarUrl = channel.avatarUrl,
        onClick = onOpen,
        modifier = modifier,
        onLongClick = { menu.value = true },
        below = {
            if (streak != null) {
                Text(streakText(streak), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = streakColor(streak))
            }
        },
    ) {
        // A missed streak Twitch still lets be saved: its past broadcast, one tap away (again while not confirmed).
        if (streak is StreakStatus.Missed || streak is StreakStatus.Saving) {
            TextButton(onClick = onSaveStreak) { Text(stringResource(R.string.streak_save_action)) }
        }
        ChannelMenuButton(
            ChannelRef(channel.id, channel.login, channel.displayName, channel.avatarUrl),
            followed = followed,
            saved = channel.saved,
            follow = follow,
            onUnfollowRequest = onUnfollowRequest,
            open = menu,
        )
    }
}

/** One or more channel names (or twitch.tv links), separated by spaces, commas or new lines. */
@Composable
private fun AddChannelsDialog(onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.saved_add)) },
        text = {
            Column {
                Text(stringResource(R.string.saved_add_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2, maxLines = 6)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

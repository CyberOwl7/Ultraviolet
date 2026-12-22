package app.ultraviolet.ui.home

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.outlined.NotificationAdd
import androidx.compose.material.icons.filled.NotificationsActive
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.rememberStreamGrid
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.follow.ChannelRef
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.common.StreamGrid
import coil3.compose.AsyncImage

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
    val openProfile = app.ultraviolet.ui.nav.LocalAppActions.current.openProfile
    var adding by rememberSaveable { mutableStateOf(false) }
    val feed = state.feed
    val pinch = rememberStreamGrid()
    val continueWatchingVm: app.ultraviolet.ui.continuewatching.ContinueWatchingViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val continueWatching by continueWatchingVm.entries.collectAsStateWithLifecycle()
    // Saving a missed streak: its past broadcast, once found.
    val openVideo = app.ultraviolet.ui.nav.LocalAppActions.current.openVideo
    androidx.compose.runtime.LaunchedEffect(state.openVideo) {
        state.openVideo?.let { route ->
            vm.videoOpened()
            openVideo(route)
        }
    }
    val onSaveStreak = { c: OfflineEntry -> vm.saveStreak(c.id, c.login, c.displayName, c.avatarUrl) }
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { Thumbnails.refresh(); vm.refresh(force = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
        StreamGrid(pinch, contentPadding) {
            state.error?.let { error ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "error") { Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.animateItem()) }
            }
            when (section) {
                HomeSection.Offline -> offlineItems(feed, state.streaks, changes, follow, openProfile, onUnfollowRequest, onSaveStreak)
                HomeSection.Activity -> activityItems(state, openProfile)
                else -> {
                    if (feed != null && feed.live.isEmpty() && feed.offline.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "noChannels") { NoChannels(guest, onBrowse, Modifier.animateItem()) }
                    } else if (feed != null && feed.live.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "nobodyLive") { NobodyLive(onBrowse, Modifier.animateItem()) }
                    }
                    // Categories followed in the app (category screen's pin); takes no room when there are none.
                    if (!guest) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "followedCategories") { FollowedCategoriesRow(Modifier.animateItem()) }
                    }
                    // Past broadcasts started and not finished (ui/continuewatching); takes no room when there are none.
                    if (continueWatching.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "continueWatching") {
                            app.ultraviolet.ui.continuewatching.ContinueWatchingRow(continueWatchingVm, Modifier.animateItem())
                        }
                    }
                    // Missed streaks Twitch still lets be saved: on top, where they're seen (also under Offline).
                    val missed = feed?.offline.orEmpty().filter {
                        val st = state.streaks[it.id]
                        st is app.ultraviolet.streaks.StreakStatus.Missed || st is app.ultraviolet.streaks.StreakStatus.Saving
                    }
                    if (missed.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "missedHeader") {
                            Text(
                                stringResource(R.string.streak_missed_header),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.animateItem(),
                            )
                        }
                        items(missed, key = { "missed:" + it.id }, span = { GridItemSpan(maxLineSpan) }) { c ->
                            OfflineRow(
                                modifier = Modifier.animateItem(),
                                channel = c,
                                followed = changes[c.id] ?: c.followed,
                                follow = follow,
                                onOpen = { openProfile(c.login) },
                                onUnfollowRequest = onUnfollowRequest,
                                streak = state.streaks[c.id],
                                onSaveStreak = { onSaveStreak(c) },
                            )
                        }
                    }
                    items(feed?.live.orEmpty(), key = { it.stream.id }) { e ->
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
                    // Adding channels saved on the phone: at the end of the list, out of the way.
                    if (feed != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "add") { AddChannelsButton(onAdd = { adding = true }, Modifier.animateItem()) }
                        // A tip, last of all (ui/onboarding); nothing when tips are off.
                        item(span = { GridItemSpan(maxLineSpan) }, key = "tip") { app.ultraviolet.ui.onboarding.TipCard(guest, Modifier.animateItem()) }
                    }
                }
            }
        }
    }
    if (adding) AddChannelsDialog(onAdd = { vm.addSaved(it); adding = false }, onDismiss = { adding = false })
}

private fun LazyGridScope.offlineItems(
    feed: FollowingFeed?,
    streaks: Map<String, app.ultraviolet.streaks.StreakStatus>,
    changes: Map<String, Boolean>,
    follow: FollowActionsViewModel,
    openProfile: (String) -> Unit,
    onUnfollowRequest: (ChannelRef) -> Unit,
    onSaveStreak: (OfflineEntry) -> Unit,
) {
    val offline = feed?.offline ?: return
    if (offline.isEmpty()) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "offlineEmpty") { HintText(stringResource(R.string.offline_empty)) }
    }
    items(offline, key = { "offline:" + it.id }, span = { GridItemSpan(maxLineSpan) }) { c ->
        OfflineRow(
            modifier = Modifier.animateItem(),
            channel = c,
            followed = changes[c.id] ?: c.followed,
            follow = follow,
            onOpen = { openProfile(c.login) },
            onUnfollowRequest = onUnfollowRequest,
            streak = streaks[c.id],
            onSaveStreak = { onSaveStreak(c) },
        )
    }
}

private fun LazyGridScope.activityItems(state: FollowingPageState, openProfile: (String) -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }, key = "activityHint") {
        Column {
            HintText(stringResource(R.string.activity_hint))
            if (state.activityLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
    val list = state.activity ?: return
    if (list.isEmpty()) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "activityEmpty") { HintText(stringResource(R.string.home_activity_empty)) }
    }
    items(list, key = { "act:" + it.channelId + ":" + it.at + ":" + (it as? ActivityItem.Scheduled)?.title }, span = { GridItemSpan(maxLineSpan) }) { a ->
        ActivityRow(a, onOpen = { openProfile(a.login) }, Modifier.animateItem())
    }
}

@Composable
private fun HintText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ActivityRow(item: ActivityItem, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    // Settings › Appearance › Date and time (the phone's formats by default).
    fun date(ms: Long) = app.ultraviolet.settings.AppDateTime.dayAndDate(context, ms)
    fun time(ms: Long) = app.ultraviolet.settings.AppDateTime.time(context, ms)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpen).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.size(width = 72.dp, height = 40.dp), verticalArrangement = Arrangement.Center) {
            if (item is ActivityItem.Scheduled && item.at <= now) {
                Text(stringResource(R.string.activity_now), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else if (item is ActivityItem.Scheduled && item.at - now <= STARTING_SOON_MS) {
                // Starting soon: how long until, instead of the date.
                Text(stringResource(R.string.activity_soon), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                Text(stringResource(R.string.activity_in_minutes, ((item.at - now) / 60_000).coerceAtLeast(1)), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            } else {
                Text(date(item.at), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                Text(time(item.at), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(item.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        if (item is ActivityItem.Scheduled && item.at > now) ScheduleReminderBell(item.channelId, item.login, item.name, item.at, item.title)
    }
}

/** A stream counts as starting soon this long before its scheduled start. */
private const val STARTING_SOON_MS = 60 * 60_000L

/** "Remind me" for a scheduled stream: a notification when it's due to start (ScheduleReminders). */
@Composable
internal fun ScheduleReminderBell(channelId: String, login: String, name: String, at: Long, title: String) {
    val reminders = app.ultraviolet.notify.rememberScheduleReminders()
    val keys by reminders.keys.collectAsStateWithLifecycle(emptySet())
    val on = app.ultraviolet.notify.ScheduleReminders.key(channelId, at) in keys
    val scope = rememberCoroutineScope()
    androidx.compose.material3.IconButton(onClick = {
        scope.launch { reminders.set(channelId, login, name, at, title, !on) }
    }) {
        Icon(
            if (on) Icons.Default.NotificationsActive else Icons.Outlined.NotificationAdd,
            stringResource(if (on) R.string.schedule_reminder_off else R.string.schedule_reminder_on),
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Nothing followed or saved yet: what the page is for, and where to start. */
@Composable
private fun NoChannels(guest: Boolean, onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    val logIn = app.ultraviolet.ui.nav.LocalAppActions.current.logIn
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
    }
}

/** There are channels, all of them offline. */
@Composable
private fun NobodyLive(onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    EmptyState(
        Icons.Default.Bedtime,
        stringResource(R.string.start_nobody_live_title),
        stringResource(R.string.start_nobody_live_text),
        modifier,
    ) {
        OutlinedButton(onClick = onBrowse) { Text(stringResource(R.string.start_browse)) }
    }
}

/** Adds channels saved on the phone (at the bottom of the live list). */
@Composable
private fun AddChannelsButton(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        OutlinedButton(onClick = onAdd) {
            Icon(Icons.Default.Add, null, Modifier.padding(end = 6.dp))
            Text(stringResource(R.string.saved_add))
        }
    }
}

/** An offline channel; hold it (or ⋮) for the menu, as on the live cards. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OfflineRow(
    channel: OfflineEntry,
    followed: Boolean,
    follow: FollowActionsViewModel,
    onOpen: () -> Unit,
    onUnfollowRequest: (ChannelRef) -> Unit,
    modifier: Modifier = Modifier,
    streak: app.ultraviolet.streaks.StreakStatus? = null,
    onSaveStreak: () -> Unit = {},
) {
    val menu = remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onOpen, onLongClickLabel = stringResource(R.string.menu), onLongClick = { menu.value = true })
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            rememberCrossfadeImage(channel.avatarUrl), null,
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer),
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(channel.displayName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val seen = channel.lastLive.takeIf { it > 0 }?.let {
                stringResource(R.string.offline_seen, DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString())
            }
            Text(
                listOfNotNull(
                    seen ?: stringResource(R.string.offline_short),
                    stringResource(R.string.nav_followed_short).takeIf { followed },
                    stringResource(R.string.nav_saved_short).takeIf { channel.saved },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (streak != null) {
                Text(streakText(streak), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = streakColor(streak))
            }
        }
        // A missed streak Twitch still lets be saved: its past broadcast, one tap away (again while not confirmed).
        if (streak is app.ultraviolet.streaks.StreakStatus.Missed || streak is app.ultraviolet.streaks.StreakStatus.Saving) {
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

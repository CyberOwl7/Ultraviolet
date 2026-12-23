package app.ultraviolet.ui.shouts

import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.shouts.Shouts
import app.ultraviolet.twitch.gql.ReceivedShout
import app.ultraviolet.twitch.gql.SentShout
import app.ultraviolet.twitch.gql.ShoutClip
import app.ultraviolet.twitch.gql.ShoutPart
import app.ultraviolet.twitch.gql.ShoutReactions
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.FullScreenDialog
import app.ultraviolet.ui.common.Loading
import app.ultraviolet.ui.common.TextTab
import app.ultraviolet.ui.common.relativeTime
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.video.VideoRoute
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ShoutsViewModel @Inject constructor(val shouts: Shouts) : ViewModel()

/** The home menu's Shouts entry, with the unread count: only for accounts Twitch gave Shouts ([Shouts.shown]). */
@Composable
fun ShoutsMenuItem(vm: ShoutsViewModel = hiltViewModel(), close: () -> Unit) {
    val access by vm.shouts.access.collectAsStateWithLifecycle()
    if (!Shouts.shown(access)) return
    val unread = access?.unread ?: 0
    AppMenuItem(
        text = { Text(stringResource(R.string.shouts_title) + if (unread > 0) " ($unread)" else "") },
        leadingIcon = { Icon(Icons.Default.Campaign, null) },
        onClick = { close(); vm.shouts.open(Shouts.Page.Received) },
    )
}

/**
 * The Shouts window, over whatever screen is open (home menu, stream manager, notification): the ones received, and
 * for streamers who can send them the ones sent and the page to write one. Placed once, in AppNav.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoutsHost(vm: ShoutsViewModel = hiltViewModel()) {
    val shouts = vm.shouts
    val open by shouts.page.collectAsStateWithLifecycle()
    val access by shouts.access.collectAsStateWithLifecycle()
    if (!Shouts.shown(access)) return
    val canSend = access?.canSend == true
    // Twitch can take sending away while the window is open.
    val page = open?.let { if (canSend) it else Shouts.Page.Received } ?: return
    val composing = page == Shouts.Page.Compose
    FullScreenDialog(
        stringResource(if (composing) R.string.shouts_write else R.string.shouts_title),
        onDismiss = shouts::close,
        onBack = if (composing) ({ shouts.open(Shouts.Page.Sent) }) else null,
    ) {
        if (canSend && !composing) {
            PrimaryTabRow(selectedTabIndex = if (page == Shouts.Page.Received) 0 else 1) {
                TextTab(R.string.shouts_tab_received, page == Shouts.Page.Received, access?.unread ?: 0) { shouts.open(Shouts.Page.Received) }
                TextTab(R.string.shouts_tab_sent, page == Shouts.Page.Sent) { shouts.open(Shouts.Page.Sent) }
            }
        }
        when (page) {
            Shouts.Page.Received -> ReceivedPage(shouts)
            Shouts.Page.Sent -> SentPage(shouts)
            Shouts.Page.Compose -> ComposePage(shouts)
        }
    }
}

/** What came of the last thing done in the window, read out by accessibility services too. */
@Composable
internal fun ShoutsNotice(shouts: Shouts) {
    val notice by shouts.notice.collectAsStateWithLifecycle()
    notice?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun ColumnScope.ReceivedPage(shouts: Shouts) {
    val feed by shouts.received.collectAsStateWithLifecycle()
    val reactions by shouts.reactions.collectAsStateWithLifecycle()
    ShoutsNotice(shouts)
    ShoutList {
        feed(feed, R.string.shouts_empty_received, retry = { shouts.open(Shouts.Page.Received) }, older = { shouts.loadOlder(Shouts.Page.Received) }, key = { it.id }) { s ->
            LaunchedEffect(s.id) { shouts.shownOnScreen(s) }
            ReceivedCard(s, reactions[s.id], shouts)
        }
    }
}

@Composable
private fun ColumnScope.SentPage(shouts: Shouts) {
    val feed by shouts.sent.collectAsStateWithLifecycle()
    ShoutsNotice(shouts)
    ShoutList {
        item(key = "write") {
            Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { WriteShout(shouts) }
        }
        feed(feed, R.string.shouts_empty_sent, retry = { shouts.open(Shouts.Page.Sent) }, older = { shouts.loadOlder(Shouts.Page.Sent) }, key = { it.id }) { s ->
            SentCard(s, shouts)
        }
    }
}

/** How many groups wait for a Shout, and the button to write one. Also in the stream manager's card. */
@Composable
private fun WriteShout(shouts: Shouts) {
    val groups by shouts.groups.collectAsStateWithLifecycle()
    val waiting = groups.shouts.count { it.canSend }
    val note = when {
        groups.failed -> stringResource(R.string.shouts_groups_failed)
        !groups.loaded -> null
        waiting > 0 -> pluralStringResource(R.plurals.shouts_waiting, waiting, waiting)
        else -> stringResource(R.string.shouts_none_waiting)
    }
    if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (groups.failed) TextButton(onClick = shouts::refreshGroups) { Text(stringResource(R.string.try_again)) }
    else FilledTonalButton(onClick = { shouts.open(Shouts.Page.Compose) }, enabled = waiting > 0) { Text(stringResource(R.string.shouts_write)) }
}

/** What the stream manager's Shouts card holds, for a streamer who can send them. */
@Composable
internal fun StreamerShouts(shouts: Shouts) {
    LaunchedEffect(Unit) { shouts.refreshGroups() }
    Text(stringResource(R.string.shouts_card_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    WriteShout(shouts)
    TextButton(onClick = { shouts.open(Shouts.Page.Sent) }) { Text(stringResource(R.string.shouts_open_sent)) }
}

@Composable
private fun ColumnScope.ShoutList(content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.weight(1f).fillMaxWidth(),
    contentPadding = PaddingValues(12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

/** [feed]'s cards, or what stands in for them, and the button for older ones. */
private fun <T> LazyListScope.feed(
    feed: Shouts.Feed<T>,
    @StringRes empty: Int,
    retry: () -> Unit,
    older: () -> Unit,
    key: (T) -> Any,
    card: @Composable (T) -> Unit,
) {
    items(feed.shouts, key = key) { card(it) }
    when {
        feed.failed -> item(key = "failed") { ErrorNote(stringResource(R.string.shouts_load_failed), onRetry = if (feed.olderCursor != null) older else retry) }
        feed.loading && (feed.shouts.isEmpty() || feed.olderCursor != null) -> item(key = "loading") { Loading() }
        feed.olderCursor != null -> item(key = "older") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton(onClick = older) { Text(stringResource(R.string.shouts_older)) } }
        }
        feed.loaded && feed.shouts.isEmpty() -> item(key = "empty") { EmptyState(Icons.Default.Campaign, null, stringResource(empty)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceivedCard(s: ReceivedShout, reactions: ShoutReactions?, shouts: Shouts) {
    val actions = LocalAppActions.current
    val context = LocalContext.current
    var deleting by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable { shouts.close(); actions.openProfile(s.fromLogin) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Avatar(s.fromAvatar, 40.dp)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(s.fromName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (!s.seen) Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) { Text(stringResource(R.string.shouts_new)) }
                        }
                        About(s.sentAtMs, s.group, s.public)
                    }
                }
                ShoutMenu(onDelete = { deleting = true }, onShare = if (s.public) ({ share(context, "${twitchChannelUrl(s.fromLogin)}/shouts/${s.id}") }) else null)
            }
            Body(s.body)
            s.clip?.let { ClipRow(it, s.fromLogin, s.fromName, s.fromAvatar, shouts) }
            s.bonus?.let { bonus ->
                if (bonus.claimed) Text(stringResource(R.string.shouts_claimed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else FilledTonalButton(onClick = { shouts.claimBonus(s) }) { Text(pluralStringResource(R.plurals.shouts_claim, bonus.points, bonus.points)) }
            }
            if (!reactions?.available.isNullOrEmpty()) {
                FlowRow(Modifier.padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    reactions?.available?.forEach { r ->
                        val name = reactionName(r.type)
                        FilterChip(
                            selected = r.type in reactions.mine,
                            onClick = { shouts.react(s, r.type) },
                            label = { Text((reactions.counts[r.type] ?: 0).toString()) },
                            leadingIcon = {
                                if (r.emoteId == null) Icon(Icons.Default.ThumbUp, null, Modifier.size(18.dp))
                                else AsyncImage(emoteUrl(r.emoteId!!), null, Modifier.size(20.dp))
                            },
                            modifier = Modifier.semantics { contentDescription = name },
                        )
                    }
                }
            }
        }
    }
    if (deleting) DeleteDialog(R.string.shouts_delete_received_text, onDelete = { shouts.delete(s) }, onDismiss = { deleting = false })
}

@Composable
private fun SentCard(s: SentShout, shouts: Shouts) {
    var deleting by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(groupName(s.group) ?: stringResource(R.string.shouts_title), style = MaterialTheme.typography.titleMedium)
                    Text(relativeTime(s.sentAtMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ShoutMenu(onDelete = { deleting = true }, onShare = null)
            }
            Body(s.body)
            s.clip?.let { ClipRow(it, "", "", null, shouts) }
            Text(
                stringResource(R.string.shouts_reached, pluralStringResource(R.plurals.shouts_viewers, s.recipients, s.recipients), s.views.toString()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (deleting) DeleteDialog(R.string.shouts_delete_sent_text, onDelete = { shouts.delete(s) }, onDismiss = { deleting = false })
}

/** When it was sent and why the viewer got it. */
@Composable
private fun About(sentAtMs: Long, group: String, public: Boolean) = Text(
    listOfNotNull(relativeTime(sentAtMs), groupName(group), if (public) stringResource(R.string.shouts_public) else null).joinToString(" · "),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun ShoutMenu(onDelete: () -> Unit, onShare: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.menu)) }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onShare != null) AppMenuItem(text = { Text(stringResource(R.string.shouts_copy_link)) }, onClick = { open = false; onShare() })
            AppMenuItem(text = { Text(stringResource(R.string.shouts_delete)) }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun DeleteDialog(@StringRes text: Int, onDelete: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    stringResource(R.string.shouts_delete_title), stringResource(text), stringResource(R.string.shouts_delete), onConfirm = onDelete, onDismiss = onDismiss,
)

/** A Shout's words with its emotes among them. */
@Composable
private fun Body(body: List<ShoutPart>) {
    val text = buildAnnotatedString {
        body.forEach {
            when (it) {
                is ShoutPart.Text -> append(it.text)
                is ShoutPart.Emote -> appendInlineContent(it.id, it.code.ifEmpty { " " })
            }
        }
    }
    val emotes = body.filterIsInstance<ShoutPart.Emote>().distinctBy { it.id }.associate { e ->
        e.id to InlineTextContent(Placeholder(1.6.em, 1.6.em, PlaceholderVerticalAlign.TextCenter)) { AsyncImage(emoteUrl(e.id), e.code, Modifier.fillMaxSize()) }
    }
    Text(text, inlineContent = emotes, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 16.dp))
}

/** The attached clip: opens in the app's video player. */
@Composable
private fun ClipRow(clip: ShoutClip, login: String, name: String, avatar: String?, shouts: Shouts) {
    val actions = LocalAppActions.current
    Row(
        Modifier.fillMaxWidth().padding(end = 16.dp).clip(MaterialTheme.shapes.medium).clickable {
            shouts.close()
            actions.openVideo(VideoRoute(VideoRoute.KIND_CLIP, clip.slug, login, name, clip.title.ifBlank { clip.slug }, avatarUrl = avatar.orEmpty()))
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(clip.thumbnailUrl, null, Modifier.width(120.dp).height(68.dp).clip(MaterialTheme.shapes.medium), contentScale = ContentScale.Crop)
        Text(clip.title.ifBlank { stringResource(R.string.shouts_clip) }, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

private fun share(context: android.content.Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

private fun emoteUrl(id: String) = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"

@Composable
private fun reactionName(type: String): String = when (type) {
    "LIKE" -> stringResource(R.string.shouts_react_like)
    "LOVE" -> stringResource(R.string.shouts_react_love)
    "LAUGH" -> stringResource(R.string.shouts_react_laugh)
    "HYPE" -> stringResource(R.string.shouts_react_hype)
    "SAD" -> stringResource(R.string.shouts_react_sad)
    else -> type.lowercase()
}

/** A viewer group's name as twitch.tv shows it, and who is in it; null for one the app doesn't know. */
internal fun groupTexts(type: String): Pair<Int, Int>? = when (type) {
    "DORMANT_RETURNER", "LAPSED_RETURN" -> R.string.shouts_group_returning to R.string.shouts_about_returning
    "SUBSCRIBER_ANNIVERSARY" -> R.string.shouts_group_sub_anniversary to R.string.shouts_about_sub_anniversary
    "WATCH_STREAK" -> R.string.shouts_group_watch_streak to R.string.shouts_about_watch_streak
    "YOU_WERE_THERE" -> R.string.shouts_group_you_were_there to R.string.shouts_about_you_were_there
    "RAID_WELCOME" -> R.string.shouts_group_raid to R.string.shouts_about_raid
    "FOLLOW_ANNIVERSARY" -> R.string.shouts_group_follow_anniversary to R.string.shouts_about_follow_anniversary
    "FIRST_TIME_CHATTERS" -> R.string.shouts_group_first_chat to R.string.shouts_about_first_chat
    "NEW_FOLLOWERS" -> R.string.shouts_group_new_followers to R.string.shouts_about_new_followers
    "NEW_SUBSCRIBERS" -> R.string.shouts_group_new_subs to R.string.shouts_about_new_subs
    "RECENT_CHATTERS" -> R.string.shouts_group_recent_chat to R.string.shouts_about_recent_chat
    "LONGSTANDING_FOLLOWERS" -> R.string.shouts_group_familiar to R.string.shouts_about_familiar
    "ENGAGED_FOLLOWERS" -> R.string.shouts_group_regulars to R.string.shouts_about_regulars
    else -> null
}

@Composable
internal fun groupName(type: String): String? = groupTexts(type)?.let { stringResource(it.first) }

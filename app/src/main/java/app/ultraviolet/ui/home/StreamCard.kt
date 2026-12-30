package app.ultraviolet.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.ui.common.BadgeShade
import app.ultraviolet.ui.common.LabelBadge
import app.ultraviolet.ui.common.LiveBadge
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.nav.LocalAppActions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberThumbnail
import app.ultraviolet.ui.common.uptime
import app.ultraviolet.ui.follow.ChannelMenuItems
import app.ultraviolet.ui.settings.LurkPriorityDialog
import app.ultraviolet.ui.follow.ChannelRef
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.follow.GroupsOfChannelDialog
import coil3.compose.AsyncImage
import app.ultraviolet.ui.common.AppDropdownMenu

/** How many tags a card shows before "+N". */
const val CARD_TAGS = 3

/** The tags to show on a card and how many are left out. */
fun visibleTags(tags: List<String>, max: Int = CARD_TAGS): Pair<List<String>, Int> =
    tags.take(max) to (tags.size - max).coerceAtLeast(0)

/**
 * How many of the card's tags (their natural [widths]) fit in [maxWidth] beside a "+N" chip for the rest ([more] plus
 * the dropped ones; [plusWidth] of N). At least 1: the first tag then stays, shortened, so it can still be tapped.
 */
fun fitTags(widths: List<Int>, more: Int, plusWidth: (Int) -> Int, gap: Int, maxWidth: Int): Int {
    for (count in widths.size downTo 2) {
        val hidden = more + widths.size - count
        val parts = widths.take(count) + listOfNotNull(if (hidden > 0) plusWidth(hidden) else null)
        if (parts.sum() + gap * (parts.size - 1) <= maxWidth) return count
    }
    return minOf(1, widths.size)
}

/**
 * How many tags to show after [fitTags] ([fit]) out of [total]: a lone first tag with less room beside "+N" (capped
 * at [maxWidth], as drawn) than [minTagWidth] (its padding plus "…") would be an empty pill, so it goes into "+N" too,
 * which then counts all [total] tags.
 */
internal fun shownTagCount(fit: Int, total: Int, plusWidth: (Int) -> Int, gap: Int, maxWidth: Int, minTagWidth: () -> Int): Int {
    if (fit != 1) return fit
    val room = if (total > 1) maxWidth - minOf(plusWidth(total - 1), maxWidth) - gap else maxWidth
    return if (room < minTagWidth()) 0 else 1
}

/**
 * A live stream (hold it, or ⋮, for the menu, e.g. "Add to multi-view"): preview (refreshed with [Thumbnails]), viewers, uptime, name, title,
 * category, a few tags and a menu (channel page, follow, save). [followed]: known follow state, null = ask when the
 * menu opens.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StreamCard(
    stream: Stream,
    followed: Boolean?,
    saved: Boolean,
    follow: FollowActionsViewModel,
    onClick: () -> Unit,
    onTag: (String) -> Unit,
    onUnfollowRequest: (ChannelRef) -> Unit,
    modifier: Modifier = Modifier,
    /** The user's watch streak here (Following page), shown below the picture with the tags ([TagsAndStreak]). */
    streak: StreakStatus? = null,
) {
    val channel = ChannelRef(stream.userId, stream.userLogin, stream.userName)
    val menu = remember { mutableStateOf(false) }
    // Pressing the card already starts finding its stream (StreamPrefetch): the tap opens it that much sooner.
    val warm = LocalAppActions.current.warmStream
    val press = remember { MutableInteractionSource() }
    LaunchedEffect(press, stream.userLogin) {
        press.interactions.collect { if (it is PressInteraction.Press) warm(stream.userLogin) }
    }
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .combinedClickable(interactionSource = press, indication = LocalIndication.current, onClick = onClick, onLongClick = { menu.value = true }),
    ) {
        Box {
            AsyncImage(
                model = rememberThumbnail(stream.thumbnail(640, 360)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer),
            )
            // A soft shade at the bottom so the uptime reads on any picture.
            Box(
                Modifier.matchParentSize().clip(RoundedCornerShape(16.dp)).background(
                    Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.45f)),
                ),
            )
            val corner by follow.avatarCorner.collectAsStateWithLifecycle()
            val avatars by follow.avatarUrls.collectAsStateWithLifecycle()
            if (corner != AvatarCorner.Off) LaunchedEffect(stream.userId) { follow.wantAvatar(stream.userId, stream.userLogin) }
            val url = avatars[stream.userId]
            // Each corner: its badges, with the avatar on the outer side when it sits there.
            CornerRow(Alignment.TopStart, corner == AvatarCorner.TopStart, url, start = true) {
                LiveBadge()
                LabelBadge(compactCount(stream.viewerCount), BadgeShade)
            }
            CornerRow(Alignment.TopEnd, corner == AvatarCorner.TopEnd, url, start = false) {}
            CornerRow(Alignment.BottomStart, corner == AvatarCorner.BottomStart, url, start = true) {}
            CornerRow(Alignment.BottomEnd, corner == AvatarCorner.BottomEnd, url, start = false) {
                uptime(stream.startedAt).takeIf { it.isNotEmpty() }?.let { LabelBadge(it, BadgeShade) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Top) {
            // In from the edge and up from the bottom, or the card's round corner cuts into the last line.
            Column(Modifier.weight(1f).padding(start = 4.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stream.userName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (followed == true) Icon(Icons.Default.Favorite, stringResource(R.string.nav_followed_short), Modifier.padding(start = 4.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    if (saved) Icon(Icons.Default.Bookmark, stringResource(R.string.nav_saved_short), Modifier.padding(start = 4.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text(stream.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (stream.gameName.isNotBlank()) {
                    Text(
                        stream.gameName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp),
                    )
                }
                TagsAndStreak(stream.tags, onTag, streak)
            }
            ChannelMenuButton(channel, followed, saved, follow, onUnfollowRequest, multiView = true, open = menu)
        }
    }
}

/** One corner of the preview: [content] (badges) and, with [avatar], the channel's picture on its outer side ([start]: left). */
@Composable
private fun BoxScope.CornerRow(
    alignment: Alignment,
    avatar: Boolean,
    avatarUrl: String?,
    start: Boolean,
    content: @Composable () -> Unit,
) {
    Row(
        Modifier.align(alignment).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (avatar && start) CardAvatar(avatarUrl)
        content()
        if (avatar && !start) CardAvatar(avatarUrl)
    }
}

/** The channel's picture on a card's preview, with a thin ring so it stands out on any picture. */
@Composable
private fun CardAvatar(url: String?) {
    AsyncImage(
        model = rememberCrossfadeImage(url),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
            .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
    )
}

/** ⋮ with [ChannelMenuItems]; asks Twitch for the follow state when opened if it isn't known. */
@Composable
fun ChannelMenuButton(
    channel: ChannelRef,
    followed: Boolean?,
    saved: Boolean,
    follow: FollowActionsViewModel,
    onUnfollowRequest: (ChannelRef) -> Unit,
    /** Offer "Add to multi-view" (live streams only). */
    multiView: Boolean = false,
    open: MutableState<Boolean> = remember { mutableStateOf(false) },
) {
    val multi by follow.multi.collectAsStateWithLifecycle()
    val mutedIds by follow.mutedIds.collectAsStateWithLifecycle()
    val lurkPercents by follow.lurkPercents.collectAsStateWithLifecycle()
    var open by open
    var known by remember(channel.id, followed) { mutableStateOf(followed) }
    var grouping by remember { mutableStateOf(false) }
    var prioritizing by remember { mutableStateOf(false) }
    if (open && known == null && follow.loggedIn) {
        LaunchedEffect(channel.id) { known = follow.isFollowing(channel.id) ?: false }
    }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.nav_channel_menu, channel.displayName)) }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ChannelMenuItems(
                channel = channel,
                following = known,
                saved = saved,
                loggedIn = follow.loggedIn,
                inMulti = if (multiView) channel.login in multi else null,
                onAddToMulti = { follow.addToMulti(channel.login) },
                onDismiss = { open = false },
                onFollow = { follow.setFollowing(channel, true) },
                onUnfollowRequest = { onUnfollowRequest(channel) },
                onSaved = { follow.setSaved(channel, it) },
                muted = channel.id in mutedIds,
                onMuted = { follow.setMuted(channel, it) },
                lurked = channel.id in lurkPercents,
                onLurked = { follow.setLurkListed(channel, it) },
                onLurkPriority = { prioritizing = true },
                // Groups are of the channels on the Following page.
                onGroups = if (known == true || saved) ({ grouping = true }) else null,
            )
        }
    }
    if (grouping) GroupsOfChannelDialog(channel, onDismiss = { grouping = false })
    lurkPercents[channel.id]?.takeIf { prioritizing }?.let { percent ->
        LurkPriorityDialog(channel.displayName, percent, { follow.setLurkPercent(channel, it) }, onDismiss = { prioritizing = false })
    }
}

/** A card at least this wide shows the streak beside its tags; a narrower one shows it under them. */
private val STREAK_BESIDE_TAGS = 300.dp

/**
 * The card's tags and, below the picture (not on it, where it would collide with the viewer count and the avatar),
 * the watch [streak]: beside the tags on a wide card, under them on a narrow one (two per row).
 */
@Composable
private fun TagsAndStreak(tags: List<String>, onTag: (String) -> Unit, streak: StreakStatus?) {
    if (streak == null) return CardTags(tags, onTag)
    val badge = @Composable { Box(Modifier.padding(top = 6.dp)) { LabelBadge(streakText(streak), streakColor(streak)) } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (tags.isNotEmpty() && maxWidth >= STREAK_BESIDE_TAGS) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) { CardTags(tags, onTag) }
                badge()
            }
        } else {
            Column { CardTags(tags, onTag); badge() }
        }
    }
}

/**
 * Up to [CARD_TAGS] tags and "+N"; tapping one searches live streams with it (Browse, see TagSearch.kt). On a narrow
 * card (two per row) the tags that don't fit move into the "+N" instead of being squeezed into empty or cut-off pills;
 * the first tag always stays, shortened with "…" if it is too long ([fitTags]).
 */
@Composable
private fun CardTags(tags: List<String>, onTag: (String) -> Unit) {
    if (tags.isEmpty()) return
    val (shown, more) = visibleTags(tags)
    SubcomposeLayout(Modifier.padding(top = 6.dp).fillMaxWidth()) { constraints ->
        val gap = 4.dp.roundToPx()
        val max = constraints.maxWidth
        fun upTo(width: Int) = if (constraints.hasBoundedWidth) Constraints(maxWidth = width.coerceAtLeast(0)) else Constraints()
        val tagSlots = subcompose("tags") { shown.forEach { TagChip(it, onClick = { onTag(it) }) } }
        val plusSlots = mutableMapOf<Int, Measurable>() // each N composed once: slot IDs must be unique
        fun plusSlot(n: Int) = plusSlots.getOrPut(n) { subcompose("+$n") { TagChip("+$n", onClick = null) }.single() }
        val fit = fitTags(tagSlots.map { it.maxIntrinsicWidth(Constraints.Infinity) }, more,
            { plusSlot(it).maxIntrinsicWidth(Constraints.Infinity) }, gap, max)
        fun plusFor(count: Int) = (more + shown.size - count).let { hidden ->
            if (hidden > 0) plusSlot(hidden).measure(upTo(max)) else null // never wider than the card
        }
        val count = if (!constraints.hasBoundedWidth) fit else shownTagCount(fit, more + shown.size,
            { plusSlot(it).maxIntrinsicWidth(Constraints.Infinity) }, gap, max,
            { subcompose("…") { TagChip("…", onClick = null) }.single().maxIntrinsicWidth(Constraints.Infinity) })
        val plus = plusFor(count)
        val room = if (plus == null) max else max - plus.width - gap
        val placed = tagSlots.take(count).mapIndexed { i, m -> m.measure(if (i == 0) upTo(room) else Constraints()) } +
            listOfNotNull(plus)
        val shownWidth = placed.sumOf { it.width } + gap * (placed.size - 1).coerceAtLeast(0)
        val layoutWidth = if (constraints.hasBoundedWidth) max else shownWidth
        layout(layoutWidth, placed.maxOfOrNull { it.height } ?: 0) {
            var x = 0
            placed.forEach { it.placeRelative(x, 0); x += it.width + gap }
        }
    }
}

@Composable
fun TagChip(text: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

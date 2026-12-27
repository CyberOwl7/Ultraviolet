package app.ultraviolet.ui.events

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.events.LiveBar
import app.ultraviolet.twitch.events.EventBar
import app.ultraviolet.twitch.events.EventLook
import app.ultraviolet.twitch.events.EventStyle
import app.ultraviolet.twitch.events.GiftEvent
import app.ultraviolet.twitch.events.Leaderboard
import app.ultraviolet.twitch.events.LocalText
import app.ultraviolet.twitch.events.Sponsor
import app.ultraviolet.ui.channel.ChatChannelTag
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.parseHexColor
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.common.rememberNow
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * The strip over the chat with what runs in the channel, as Twitch's own app has it: one thing at a time, more by swiping (or
 * after a while by itself). A tap opens the "What's on" window ([EventsSheet]), the puzzle piece the channel's extensions, ×
 * puts the shown one away. [categoryId]: the stream's, for bars that only belong there.
 */
@Composable
fun EventStrip(categoryId: String?, room: EventsRoom = hiltViewModel<EventsViewModel>().room) {
    LaunchedEffect(categoryId) { room.category(categoryId) }
    val ui by room.ui.collectAsStateWithLifecycle()
    Leaving(ui.strip.map { StripItem(it) }.ifEmpty { null }) { items ->
        EventStripContent(items, onOpen = { room.openSheet(it.item) }, onDismiss = { room.dismiss(it.item) })
    }
}

/** One channel's part in a strip shared by several: its [room], [tag] and its stream's category. */
internal data class StripChannel(val tag: ChatChannelTag, val room: EventsRoom, val categoryId: String?)

/** The multi-view's strip: what runs in all of [channels], what is over soonest first, each page with its channel's name. */
@Composable
internal fun SharedEventStrip(channels: List<StripChannel>) {
    val items = sharedStrip(
        channels.map { c ->
            key(c.tag.id) {
                LaunchedEffect(c.room, c.categoryId) { c.room.category(c.categoryId) }
                c.tag to c.room.ui.collectAsStateWithLifecycle().value.strip
            }
        },
    )
    val room = { item: StripItem -> channels.firstOrNull { it.tag.id == item.channel?.id }?.room ?: channels.firstOrNull()?.room }
    Leaving(items.ifEmpty { null }) { shown ->
        EventStripContent(shown, onOpen = { room(it)?.openSheet(it.item) }, onDismiss = { room(it)?.dismiss(it.item) })
    }
}

/** The pages of several channels in one strip; of a single one, without its name. */
internal fun sharedStrip(channels: List<Pair<ChatChannelTag, List<EventItem>>>): List<StripItem> =
    channels.flatMap { (tag, items) -> items.map { StripItem(it, tag.takeIf { channels.size > 1 }) } }.sortedBy { it.item.rank }

/** A page of the strip. [channel]: whose it is, where several share the strip. */
internal data class StripItem(val item: EventItem, val channel: ChatChannelTag? = null) {
    /** (The same bar of the event list may run in several channels.) */
    val key: String get() = channel?.id.orEmpty() + "/" + item.key
}

@Composable
internal fun EventStripContent(items: List<StripItem>, onOpen: (StripItem) -> Unit, onDismiss: (StripItem) -> Unit) {
    val current by rememberUpdatedState(items)
    val pager = rememberPagerState { current.size }
    TurnPages(pager)
    // The page may be past the end for a moment after one went.
    val shown = items[pager.currentPage.coerceIn(items.indices)]
    val extensions = items.lastOrNull { it.item is EventItem.Extensions && it.channel == shown.channel }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh), verticalAlignment = Alignment.CenterVertically) {
        val place = stringResource(R.string.events_page, items.indexOf(shown) + 1, items.size)
        Box(Modifier.weight(1f).semantics { if (items.size > 1) stateDescription = place }) {
            HorizontalPager(pager, key = { current.getOrNull(it)?.key ?: it }) { i -> items.getOrNull(i)?.let { StripPage(it, onClick = { onOpen(it) }) } }
            if (items.size in 2..MAX_DOTS) Dots(items.size, items.indexOf(shown), Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp))
        }
        if (extensions != null && shown != extensions) {
            IconButton(onClick = { onOpen(extensions) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Extension, stringResource(R.string.ext_open), Modifier.size(18.dp))
            }
        }
        IconButton(onClick = { onDismiss(shown) }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Close, stringResource(R.string.chat_dismiss), Modifier.size(18.dp))
        }
    }
}

/** Turns to the next page now and then, until the viewer turns one: not with animations off or a screen reader on. */
@Composable
private fun TurnPages(pager: PagerState) {
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    val context = LocalContext.current
    var byHand by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pager, dragged) {
        if (dragged) byHand = true
        val reader = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
        if (byHand || reader || Motion.animationsOff(context)) return@LaunchedEffect
        while (true) {
            delay(TURN_MS)
            if (pager.pageCount > 1) pager.animateScrollToPage((pager.currentPage + 1) % pager.pageCount, animationSpec = Motion.move())
        }
    }
}

private const val TURN_MS = 12_000L

@Composable
private fun Dots(count: Int, at: Int, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(count) { i ->
            Box(Modifier.size(3.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (i == at) 0.9f else 0.35f)))
        }
    }
}

/** With more pages than this (several channels) there are no dots. */
private const val MAX_DOTS = 10

@Composable
private fun StripPage(page: StripItem, onClick: () -> Unit) {
    val open = stringResource(R.string.events_open)
    val click = Modifier.fillMaxWidth().clickable(onClickLabel = open, onClick = onClick)
    val channel = page.channel
    if (channel == null) StripPage(page.item, click) else Column(click) {
        Text(
            channel.name, Modifier.padding(start = 12.dp, end = 8.dp, top = 2.dp), color = channel.color, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        StripPage(page.item, Modifier.fillMaxWidth())
    }
}

@Composable
private fun StripPage(item: EventItem, base: Modifier) {
    when (item) {
        is EventItem.Gifts -> GiftsPage(item.gifts, item.look, base)
        is EventItem.Bar -> BarPage(item.bar, base)
        is EventItem.Sponsored -> SponsorPage(item.sponsor, base)
        is EventItem.Charity -> ProgressPage(
            base, item.drive.logoUrl, Icons.Default.VolunteerActivism, stringResource(R.string.events_charity, item.drive.name),
            stringResource(R.string.events_charity_raised, compactCount(item.drive.raised), compactCount(item.drive.target)),
            part(item.drive.raised, item.drive.target), MaterialTheme.colorScheme.primary,
        )
        is EventItem.Goal -> ProgressPage(
            base, null, Icons.Default.Flag, item.goal.description.ifBlank { stringResource(goalTitle(item.goal.type)) }, goalProgress(item.goal), item.goal.fraction,
            item.goal.color?.let(::parseHexColor)?.readable() ?: MaterialTheme.colorScheme.primary,
        )
        is EventItem.Board -> BoardPage(item.board, base)
        is EventItem.Extensions -> PageRow(base) {
            Icon(Icons.Default.Extension, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Lines(pluralStringResource(R.plurals.ext_count, item.list.size, item.list.size), item.list.joinToString(" · ") { it.name })
        }
    }
}

internal fun part(done: Long, of: Long): Float = if (of <= 0) 0f else (done.toFloat() / of).coerceIn(0f, 1f)

/** All pages are the same height, so turning one doesn't move the chat. */
@Composable
private fun PageRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.heightIn(min = PAGE_HEIGHT).padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 7.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = content,
)

private val PAGE_HEIGHT = 48.dp

@Composable
private fun RowScope.Lines(title: String, text: String?, color: Color = MaterialTheme.colorScheme.onSurface, progress: Float? = null, bar: Color = color) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!text.isNullOrBlank()) Text(text, style = MaterialTheme.typography.labelMedium, color = color.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (progress != null) {
            val done by animateFloatAsState(progress, Motion.move(), label = "event")
            ProgressBar({ done }, Modifier.padding(top = 3.dp), color = bar)
        }
    }
}

@Composable
internal fun Picture(url: String?, instead: ImageVector, tint: Color, size: Dp = 34.dp) {
    if (url == null) Icon(instead, null, Modifier.size(20.dp), tint = tint)
    else AsyncImage(rememberCrossfadeImage(url), null, Modifier.size(size).clip(MaterialTheme.shapes.small))
}

/** "2 more gift subs to reach Level 3", or how far it is where Twitch doesn't say what a gift counts for. */
@Composable
internal fun giftsLeftText(g: GiftEvent): String {
    val left = g.giftsLeft
    return if (left != null) pluralStringResource(R.plurals.events_gifts_left, left, compactCount(left), g.level + 1)
    else stringResource(R.string.events_percent_left, (g.fraction * 100).toInt(), g.level + 1)
}

@Composable
private fun GiftsPage(g: GiftEvent, look: EventLook?, modifier: Modifier) {
    val now = rememberNow(60_000)
    val style = look?.styleAt(now, g.partnerShown) ?: EventStyle()
    val colors = eventColors(style)
    PageRow(modifier.background(colors.background)) {
        Picture(style.imageUrl, Icons.Default.CardGiftcard, colors.text)
        Lines(stringResource(R.string.events_level, g.level), giftsLeftText(g), colors.text, g.fraction, colors.accent)
    }
}

/** A text of a bar with its numbers in it, or null when one is missing. */
@Composable
internal fun barText(bar: LiveBar, text: (EventBar) -> LocalText): String? {
    val t = text(bar.bar)
    return if (t.isEmpty) null else EventBar.fill(localText(t), bar.values)
}

/** How full the bar's progress is, or null when it has none. */
internal fun barProgress(bar: LiveBar): Float? {
    val source = bar.bar.source ?: return null
    val target = bar.values[source.target]?.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
    return ((bar.values[source.current]?.toDoubleOrNull() ?: return null) / target).toFloat().coerceIn(0f, 1f)
}

@Composable
private fun BarPage(bar: LiveBar, modifier: Modifier) {
    val colors = eventColors(bar.bar.style)
    PageRow(modifier.background(colors.background)) {
        Picture(bar.bar.style.imageUrl, Icons.Default.Campaign, colors.text)
        Lines(barText(bar) { it.title } ?: "", barText(bar) { it.text }, colors.text, barProgress(bar), colors.accent)
    }
}

@Composable
internal fun sponsorText(s: Sponsor): String = when (s.kind) {
    Sponsor.Kind.Banner -> s.message
    Sponsor.Kind.SubDiscount -> stringResource(R.string.events_sponsor_subs, s.name)
    Sponsor.Kind.GiftMatch -> stringResource(R.string.events_sponsor_gifts, s.name)
}

@Composable
private fun SponsorPage(s: Sponsor, modifier: Modifier) {
    val colors = eventColors(EventStyle(background = s.color))
    PageRow(modifier.background(colors.background)) {
        Picture(s.logoUrl, Icons.Default.Campaign, colors.text)
        Lines(stringResource(R.string.events_sponsor, s.name), sponsorText(s), colors.text, part(s.current, s.target).takeIf { s.target > 0 }, colors.accent)
    }
}

@Composable
private fun ProgressPage(modifier: Modifier, picture: String?, icon: ImageVector, title: String, text: String, progress: Float, color: Color) = PageRow(modifier) {
    Picture(picture, icon, color)
    Lines(title, text, progress = progress, bar = color)
}

/** The first three of a leaderboard. */
@Composable
private fun BoardPage(b: Leaderboard, modifier: Modifier) = PageRow(modifier) {
    Icon(Icons.Default.Leaderboard, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    val period = periodTitle(b.period)?.let { stringResource(it) }
    val first = b.rows.take(3)
    Lines(
        listOfNotNull(stringResource(boardTitle(b.kind)), period).joinToString(" · "),
        if (b.kind == Leaderboard.Kind.Clips) first.first().let { "${it.clip?.title} · ${boardScore(b.kind, it.score)}" }
        else first.joinToString("   ") { "${it.rank}. ${it.name} ${compactCount(it.score)}" },
    )
}

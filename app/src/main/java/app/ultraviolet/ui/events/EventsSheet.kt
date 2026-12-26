package app.ultraviolet.ui.events

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.events.LiveBar
import app.ultraviolet.twitch.events.EventLook
import app.ultraviolet.twitch.events.EventStyle
import app.ultraviolet.twitch.events.GiftEvent
import app.ultraviolet.twitch.events.Leaderboard
import app.ultraviolet.twitch.events.Ranked
import app.ultraviolet.twitch.events.Sponsor
import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.ChipChoices
import app.ultraviolet.ui.common.ProgressBar
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.ui.common.parseHexColor
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.video.VideoRoute
import app.ultraviolet.websession.WebSessionPurpose
import coil3.compose.AsyncImage

/** What the buttons in the window do. [onPage] and [onBits] are null where they need a login there isn't. */
data class EventsActions(
    val onPage: ((WebSessionPurpose) -> Unit)? = null,
    val onBits: (() -> Unit)? = null,
    val onExtension: (ChannelExtension) -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/** "What's on": everything that runs in the channel, one under the other; opened at [at] (an item's key). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsSheet(ui: EventsUi, at: String?, actions: EventsActions) {
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { EventsSheetContent(ui, at, actions) }
}

@Composable
internal fun EventsSheetContent(ui: EventsUi, at: String?, actions: EventsActions) {
    val boards = ui.items.filterIsInstance<EventItem.Board>()
    val goals = ui.items.filterIsInstance<EventItem.Goal>()
    // The boards share a card, as do the goals: each stands where its first one is.
    val cards = ui.items.filter { (it !is EventItem.Board || it == boards.first()) && (it !is EventItem.Goal || it == goals.first()) }
    val opened = ui.items.firstOrNull { it.key == at }
    val list = rememberLazyListState()
    LaunchedEffect(at) {
        val card = when (opened) {
            is EventItem.Board -> boards.first()
            is EventItem.Goal -> goals.first()
            else -> opened
        }
        cards.indexOf(card).takeIf { it > 0 }?.let { list.scrollToItem(it + 1) }
    }
    LazyColumn(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(), list,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.events_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }) }
        if (cards.isEmpty()) item { Text(stringResource(R.string.events_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(cards, key = { it.key }) { item ->
            when (item) {
                is EventItem.Gifts -> GiftsCard(item.gifts, item.look, actions)
                is EventItem.Bar -> BarCard(item.bar)
                is EventItem.Sponsored -> SponsorCard(item.sponsor, actions)
                is EventItem.Charity -> EventCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Picture(item.drive.logoUrl, Icons.Default.VolunteerActivism, MaterialTheme.colorScheme.primary, 44.dp)
                        Title(stringResource(R.string.events_charity, item.drive.name))
                    }
                    ProgressBar({ part(item.drive.raised, item.drive.target) }, height = 6.dp)
                    Quiet(stringResource(R.string.events_charity_raised, compactCount(item.drive.raised), compactCount(item.drive.target)))
                }
                is EventItem.Goal -> GoalsCard(goals)
                is EventItem.Board -> BoardsCard(boards.map { it.board }, (opened as? EventItem.Board)?.board?.kind, actions)
                is EventItem.Extensions -> ExtensionsCard(item.list, actions.onExtension)
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun EventCard(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

@Composable
private fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier.semantics { heading() })

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

@Composable
private fun GiftsCard(g: GiftEvent, look: EventLook?, actions: EventsActions) {
    val now = rememberNow()
    val style = look?.styleAt(now, g.partnerShown) ?: EventStyle()
    val colors = eventColors(style)
    val context = LocalContext.current
    EventCard {
        Column(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.background).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Picture(style.imageUrl, Icons.Default.CardGiftcard, colors.text, 52.dp)
                Column {
                    val name = look?.name?.takeIf { !it.isEmpty }?.let { localText(it) } ?: stringResource(R.string.events_gift_event)
                    Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.text, modifier = Modifier.semantics { heading() })
                    look?.partnerAt(now, g.partnerShown)?.let {
                        Text(stringResource(R.string.events_with_partner, localText(it)), style = MaterialTheme.typography.labelMedium, color = colors.text)
                    }
                }
            }
            Text(stringResource(R.string.events_level, g.level), style = MaterialTheme.typography.titleMedium, color = colors.text)
            ProgressBar({ g.fraction }, color = colors.accent, height = 8.dp)
            Text(giftsLeftText(g), style = MaterialTheme.typography.bodyMedium, color = colors.text)
        }
        look?.aboutAt(now)?.takeIf { !it.isEmpty }?.let { Text(localText(it), style = MaterialTheme.typography.bodyMedium) }
        g.endsAtMillis?.let { Quiet(stringResource(R.string.events_ends_in, timeLeft(it, now))) }
        if (g.rewards.isNotEmpty()) {
            Title(stringResource(R.string.events_rewards), Modifier.padding(top = 4.dp))
            Quiet(g.nextReward?.let { stringResource(R.string.events_next_reward, it) } ?: stringResource(R.string.events_all_unlocked))
            // The levels reached last and the ones to come first; there are up to fifty.
            val levels = g.rewards.groupBy { it.level }.toSortedMap().entries.toList()
            val from = levels.indexOfFirst { it.key > g.level }.let { if (it < 0) levels.size - 1 else it - 1 }.coerceAtLeast(0)
            var all by rememberSaveable { mutableStateOf(false) }
            (if (all) levels else levels.drop(from).take(REWARD_LEVELS)).forEach { (level, rewards) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(72.dp)) {
                        Text(stringResource(R.string.events_level, level), style = MaterialTheme.typography.labelLarge)
                        if (level <= g.level) {
                            Icon(Icons.Default.CheckCircle, stringResource(R.string.events_unlocked), Modifier.padding(top = 2.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    RewardRow(rewards, Modifier.weight(1f))
                }
            }
            if (!all && levels.size > REWARD_LEVELS) TextAction(stringResource(R.string.following_show_all)) { all = true }
        }
        if (g.topGifters.isNotEmpty()) {
            Title(stringResource(R.string.events_top_gifters), Modifier.padding(top = 4.dp))
            g.topGifters.forEach { RankedRow(it, boardScore(Leaderboard.Kind.Gifts, it.score), actions) }
        }
        Buttons {
            actions.onPage?.let { open -> Action(stringResource(R.string.events_gift_subs), Icons.Default.CardGiftcard) { actions.onDismiss(); open(WebSessionPurpose.GiftSubs) } }
            look?.link?.let { link -> OutlinedAction(stringResource(R.string.events_more)) { Browser.openOrTell(context, link) } }
        }
    }
}

private const val REWARD_LEVELS = 3

@Composable
private fun Buttons(content: @Composable RowScope.() -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun Action(text: String, icon: ImageVector, onClick: () -> Unit) = Button(onClick = onClick) {
    Icon(icon, null, Modifier.size(18.dp))
    Text(text, Modifier.padding(start = 8.dp))
}

/** A button that leads out of the app. */
@Composable
private fun OutlinedAction(text: String, onClick: () -> Unit) = OutlinedButton(onClick = onClick) {
    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp))
    Text(text, Modifier.padding(start = 8.dp))
}

@Composable
private fun TextAction(text: String, onClick: () -> Unit) = TextButton(onClick = onClick) { Text(text) }

@Composable
private fun BarCard(bar: LiveBar) {
    val colors = eventColors(bar.bar.style)
    val context = LocalContext.current
    EventCard {
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.background).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Picture(bar.bar.style.imageUrl, Icons.Default.Campaign, colors.text, 52.dp)
                Text(barText(bar) { it.title }.orEmpty(), style = MaterialTheme.typography.titleMedium, color = colors.text, modifier = Modifier.semantics { heading() })
            }
            barProgress(bar)?.let { p -> ProgressBar({ p }, color = colors.accent, height = 8.dp) }
            barText(bar) { it.text }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.text) }
        }
        barText(bar) { it.details }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        bar.bar.source?.endsAt?.let { bar.values[it] }?.let { epochMillis(it) }?.let { Quiet(stringResource(R.string.events_ends_in, timeLeft(it, rememberNow()))) }
        bar.bar.link?.let { link ->
            OutlinedAction(barText(bar) { it.button } ?: stringResource(R.string.events_more)) { Browser.openOrTell(context, link) }
        }
        Quiet(stringResource(R.string.events_by_list))
    }
}

@Composable
private fun SponsorCard(s: Sponsor, actions: EventsActions) {
    val context = LocalContext.current
    EventCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Picture(s.logoUrl, Icons.Default.Campaign, MaterialTheme.colorScheme.primary, 52.dp)
            Title(stringResource(R.string.events_sponsor, s.name))
        }
        sponsorText(s).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (s.target > 0) {
            ProgressBar({ part(s.current, s.target) }, color = s.color?.let(::parseHexColor)?.readable() ?: MaterialTheme.colorScheme.primary, height = 6.dp)
            Quiet(stringResource(R.string.events_goal_progress, compactCount(s.current), compactCount(s.target)))
        }
        s.endsAtMillis?.let { Quiet(stringResource(R.string.events_ends_in, timeLeft(it, rememberNow()))) }
        Quiet(stringResource(R.string.events_sponsor_ad))
        Buttons {
            s.url?.let { url -> OutlinedAction(stringResource(R.string.events_sponsor_visit)) { Browser.openOrTell(context, url) } }
            val purpose = when (s.kind) {
                Sponsor.Kind.Banner -> null
                Sponsor.Kind.SubDiscount -> WebSessionPurpose.Subscribe
                Sponsor.Kind.GiftMatch -> WebSessionPurpose.GiftSubs
            }
            if (purpose != null) {
                actions.onPage?.let { open ->
                    Action(stringResource(if (purpose == WebSessionPurpose.Subscribe) R.string.bits_subscribe else R.string.events_gift_subs), Icons.Default.CardGiftcard) { actions.onDismiss(); open(purpose) }
                }
            }
        }
    }
}

@Composable
private fun GoalsCard(goals: List<EventItem.Goal>) = EventCard {
    Title(stringResource(R.string.events_goals))
    goals.forEach { (goal) ->
        val kind = stringResource(goalTitle(goal.type))
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(goal.description.ifBlank { kind }, style = MaterialTheme.typography.bodyLarge)
            ProgressBar({ goal.fraction }, color = goal.color?.let(::parseHexColor)?.readable() ?: MaterialTheme.colorScheme.primary, height = 6.dp)
            Quiet(listOfNotNull(kind.takeIf { goal.description.isNotBlank() }, goalProgress(goal)).joinToString(" · "))
        }
    }
}

@Composable
private fun BoardsCard(boards: List<Leaderboard>, first: Leaderboard.Kind?, actions: EventsActions) = EventCard {
    var picked by rememberSaveable { mutableStateOf(first ?: boards.first().kind) }
    val b = boards.firstOrNull { it.kind == picked } ?: boards.first()
    if (boards.size > 1) ChipChoices(boards.map { it.kind }, b.kind, { picked = it }, Modifier) { stringResource(boardTitle(it)) }
    else Title(stringResource(boardTitle(b.kind)))
    val now = rememberNow()
    Quiet(
        listOfNotNull(periodTitle(b.period)?.let { stringResource(it) }, b.endsAtMillis?.let { stringResource(R.string.events_resets_in, timeLeft(it, now)) }).joinToString(" · "),
    )
    b.rows.forEach { RankedRow(it, boardScore(b.kind, it.score), actions) }
    b.own?.takeIf { it.rank > 0 }?.let { Text(stringResource(R.string.events_your_place, it.rank, boardScore(b.kind, it.score)), style = MaterialTheme.typography.bodyMedium) }
    when (b.kind) {
        Leaderboard.Kind.Gifts -> actions.onPage?.let { open -> Action(stringResource(R.string.events_gift_subs), Icons.Default.CardGiftcard) { actions.onDismiss(); open(WebSessionPurpose.GiftSubs) } }
        Leaderboard.Kind.Bits -> actions.onBits?.let { open -> Action(stringResource(R.string.events_cheer), Icons.Default.Diamond) { actions.onDismiss(); open() } }
        Leaderboard.Kind.Clips -> Unit
    }
}

/** A place on a leaderboard; a tap opens the person's channel page, or the clip. */
@Composable
private fun RankedRow(r: Ranked, score: String, actions: EventsActions) {
    val app = LocalAppActions.current
    val clip = r.clip
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable {
            actions.onDismiss()
            if (clip != null) app.openVideo(VideoRoute(VideoRoute.KIND_CLIP, clip.slug, login = "", channelName = "", title = clip.title)) else app.openProfile(r.login)
        }.heightIn(min = 40.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(r.rank.toString(), style = MaterialTheme.typography.titleSmall, color = if (r.rank <= 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(22.dp))
        if (clip != null) AsyncImage(rememberCrossfadeImage(clip.thumbnailUrl), null, Modifier.width(72.dp).height(40.dp).clip(MaterialTheme.shapes.extraSmall))
        Column(Modifier.weight(1f)) {
            Text(clip?.title ?: r.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (clip != null) Quiet(r.name)
        }
        Text(score, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ExtensionsCard(list: List<ChannelExtension>, onOpen: (ChannelExtension) -> Unit) = EventCard {
    Title(stringResource(R.string.ext_title))
    Quiet(stringResource(R.string.ext_note))
    list.forEach { e ->
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onOpen(e) }.heightIn(min = 52.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(40.dp), Alignment.Center) { Picture(e.iconUrl, Icons.Default.Extension, MaterialTheme.colorScheme.primary, 40.dp) }
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val about = remember(e) { e.summary.replace('\n', ' ').trim() }
                Quiet(
                    when {
                        !e.mobile && e.place != ChannelExtension.Place.Panel -> stringResource(R.string.ext_overlay)
                        about.isNotEmpty() -> about
                        else -> stringResource(R.string.ext_by, e.author)
                    },
                )
            }
        }
    }
}

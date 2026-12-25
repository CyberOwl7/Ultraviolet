package app.ultraviolet.emotes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.pinchGrid
import app.ultraviolet.ui.common.rememberPinchGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import app.ultraviolet.ui.common.PinchGridState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteSection
import app.ultraviolet.twitch.emotes.EmoteUsage
import app.ultraviolet.twitch.helix.User
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import app.ultraviolet.ui.common.AppDropdownMenu

/**
 * The emote picker: only emotes usable in this channel ([EmoteCatalog][app.ultraviolet.twitch.emotes.EmoteCatalog]),
 * grouped (Favorites, Recently used, Most used, this channel's Twitch and 7TV/BTTV/FFZ emotes, other channels'
 * Twitch emotes per channel, Twitch's special and global ones, the global 7TV/BTTV/FFZ ones), a row to jump between
 * the groups, and a search across all of them.
 *
 * Tap an emote to insert it ([onPick]); hold it to add it to (or remove it from) Favorites or see its details.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmotePickerSheet(emotes: ChatEmotes, onPick: (Emote) -> Unit, onDismiss: () -> Unit) {
    val catalog by emotes.catalog.collectAsStateWithLifecycle()
    val twitch by emotes.twitch.collectAsStateWithLifecycle()
    val usage by emotes.usage.collectAsStateWithLifecycle()
    val owners by emotes.ownerUsers.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val recentCount by emotes.prefs.recentCount.collectAsStateWithLifecycle(EmotePrefs.DEFAULT_RECENT)
    val sections = remember(catalog, usage, recentCount) { catalog?.sections(usage, recentLimit = recentCount, mostUsedLimit = SHORTLIST_MAX).orEmpty() }
    val results = remember(query, catalog, usage) { if (query.isBlank()) null else catalog?.search(query, emotes.habits()).orEmpty() }
    val actions = EmoteActions(
        usage = usage,
        onPick = {
            emotes.recordPick(query, it)
            onPick(it)
        },
        onToggleFavorite = emotes::toggleFavorite,
        onInfo = { EmoteTaps.tap(EmoteTap(it, emotes.channelId)) },
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded), // straight to full height, no half step
        ),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.75f)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                placeholder = { Text(stringResource(R.string.emotes_search)) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
            )
            when {
                results != null -> {
                    val grid = rememberLazyGridState()
                    EmoteGrid(grid) {
                        if (results.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Empty(stringResource(R.string.emotes_no_match)) }
                        items(results, key = { it.key + "|" + it.name }) { EmoteCell(it, actions) }
                    }
                }
                catalog == null || (sections.isEmpty() && twitch == null) ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                sections.isEmpty() -> Empty(stringResource(R.string.emotes_none))
                else -> SectionedGrid(sections, owners, loadingTwitch = twitch == null, actions)
            }
        }
    }
}

/** What an emote cell can do. */
private class EmoteActions(
    val usage: EmoteUsage,
    val onPick: (Emote) -> Unit,
    val onToggleFavorite: (Emote) -> Unit,
    val onInfo: (Emote) -> Unit,
)

@Composable
private fun SectionedGrid(allSections: List<EmoteSection>, owners: Map<String, User>, loadingTwitch: Boolean, actions: EmoteActions) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pinch = rememberEmotePinch()
        // Columns as GridCells.Adaptive works them out (width minus EmoteGrid's padding, over the cell size).
        // In pixels, rounded the same way, so the count always matches the grid's.
        val columns = with(LocalDensity.current) {
            ((constraints.maxWidth - 2 * 8.dp.roundToPx()) / pinch.sizeDp.dp.roundToPx()).coerceAtLeast(1)
        }
        val sections = remember(allSections, columns) { allSections.map { it.fullRows(columns) } }
        Column(Modifier.fillMaxSize()) { SectionedGridContent(sections, owners, loadingTwitch, actions, pinch) }
    }

@Composable
private fun SectionedGridContent(
    sections: List<EmoteSection>,
    owners: Map<String, User>,
    loadingTwitch: Boolean,
    actions: EmoteActions,
    pinch: PinchGridState,
) {
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    // Grid index of each section's header: headers and emotes are all items of one grid.
    val headerIndex = remember(sections) { sections.runningFold(0) { at, s -> at + 1 + s.emotes.size }.dropLast(1) }
    val current by remember(headerIndex) {
        derivedStateOf { headerIndex.indexOfLast { it <= grid.firstVisibleItemIndex }.coerceAtLeast(0) }
    }
    val jumpRow = rememberLazyListState()
    LaunchedEffect(current) { jumpRow.animateScrollToItem(current) }

    LazyRow(
        state = jumpRow,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        itemsIndexed(sections, key = { _, s -> s.id }) { i, section ->
            FilterChip(
                selected = i == current,
                onClick = { scope.launch { grid.scrollToItem(headerIndex[i]) } },
                label = { Text(sectionLabel(section, owners, short = true), maxLines = 1) },
                leadingIcon = { SectionIcon(section, owners) },
            )
        }
    }
    EmoteGrid(grid, pinch) {
        sections.forEach { section ->
            item(key = "h:" + section.id, span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                Row(Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionIcon(section, owners)
                    Text(
                        sectionLabel(section, owners, short = false),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            items(section.emotes, key = { section.id + "/" + it.key + "|" + it.name }, contentType = { "emote" }) { EmoteCell(it, actions) }
        }
        if (loadingTwitch) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            }
        }
    }
}

@Composable
private fun EmoteGrid(
    state: LazyGridState,
    pinch: PinchGridState = rememberEmotePinch(),
    content: LazyGridScope.() -> Unit,
) {
    LazyVerticalGrid(
        state = state,
        columns = pinch.cells,
        modifier = Modifier.fillMaxSize().pinchGrid(pinch).padding(horizontal = 8.dp),
        content = content,
    )
}

@Composable
private fun rememberEmotePinch() = rememberPinchGrid("emotes", defaultDp = 68f, minDp = 40f, maxDp = 160f)

/** Most used shows about [SHORTLIST] emotes, rounded up to whole rows; Recently used as many as Settings › Emotes says. */
private const val SHORTLIST = 24
private const val SHORTLIST_MAX = 48

private fun EmoteSection.fullRows(columns: Int): EmoteSection {
    if (kind != EmoteSection.Kind.MostUsed) return this
    val target = (SHORTLIST + columns - 1) / columns * columns
    return copy(emotes = emotes.take(target.coerceAtMost(SHORTLIST_MAX)))
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EmoteCell(emote: Emote, actions: EmoteActions) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Box {
        Column(
            Modifier
                .combinedClickable(
                    onClick = { actions.onPick(emote) },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                )
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmoteImage(emote, 32.dp, maxWidth = 60.dp)
            Text(emote.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            val favorite = actions.usage.isFavorite(emote.key)
            MenuEntry(if (favorite) R.string.emote_info_unfavorite else R.string.emote_info_favorite, if (favorite) Icons.Default.Star else Icons.Outlined.StarBorder) {
                menu = false
                actions.onToggleFavorite(emote)
            }
            MenuEntry(R.string.emote_info_details, Icons.Outlined.Info) {
                menu = false
                actions.onInfo(emote)
            }
        }
    }
}

@Composable
private fun SectionIcon(section: EmoteSection, owners: Map<String, User>) {
    val owner = section.ownerId?.let { owners[it] }
    if (owner != null && owner.profileImageUrl.isNotBlank()) {
        AsyncImage(owner.profileImageUrl, null, Modifier.size(18.dp).clip(CircleShape))
        return
    }
    val icon = when (section.kind) {
        EmoteSection.Kind.Favorites -> Icons.Default.Star
        EmoteSection.Kind.Recent -> Icons.Default.History
        EmoteSection.Kind.MostUsed -> Icons.AutoMirrored.Filled.TrendingUp
        EmoteSection.Kind.Channel, EmoteSection.Kind.ChannelThirdParty, EmoteSection.Kind.OtherChannel -> Icons.Default.Tv
        EmoteSection.Kind.TwitchSpecial -> Icons.Default.WorkspacePremium
        EmoteSection.Kind.TwitchGlobal, EmoteSection.Kind.ThirdPartyGlobal -> Icons.Default.Public
    }
    Icon(icon, null, Modifier.size(18.dp))
}

@Composable
private fun sectionLabel(section: EmoteSection, owners: Map<String, User>, short: Boolean): String {
    val provider = section.provider?.label.orEmpty()
    return when (section.kind) {
        EmoteSection.Kind.Favorites -> stringResource(R.string.emotes_group_favorites)
        EmoteSection.Kind.Recent -> stringResource(R.string.emotes_group_recent)
        EmoteSection.Kind.MostUsed -> stringResource(R.string.emotes_group_most_used)
        EmoteSection.Kind.Channel -> stringResource(R.string.emotes_group_channel)
        EmoteSection.Kind.ChannelThirdParty ->
            if (short) provider else stringResource(R.string.emotes_group_channel_provider, provider)
        EmoteSection.Kind.OtherChannel -> section.ownerId?.let { owners[it]?.displayName } ?: stringResource(R.string.emotes_group_other_channel)
        EmoteSection.Kind.TwitchSpecial -> stringResource(R.string.emotes_group_twitch_special)
        EmoteSection.Kind.TwitchGlobal -> stringResource(R.string.emotes_group_twitch_global)
        EmoteSection.Kind.ThirdPartyGlobal -> stringResource(R.string.emotes_group_global_provider, provider)
    }
}

/** The suggested emotes, best first, shown above the chat input; tap one to put it in the message. */
@Composable
fun EmoteSuggestions(suggestions: List<EmoteOffer>, onPick: (EmoteOffer) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier, rememberListFromStart(suggestions), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(suggestions, key = { it.emote.provider.name + ":" + it.emote.name }) { offer ->
            val emote = offer.emote
            SuggestionChip(
                onClick = { onPick(offer) },
                icon = { EmoteImage(emote, 20.dp) },
                label = { Text(emote.name, maxLines = 1) },
            )
        }
    }
}

/**
 * The state of a row that goes back to its start whenever [content] changes. A lazy list holds on to the item that was
 * first: with better suggestions coming in before it, those would end up out of sight to the left.
 */
@Composable
internal fun rememberListFromStart(content: Any): LazyListState {
    val state = rememberLazyListState()
    val shown = remember { arrayOf<Any>(content) }
    SideEffect {
        if (shown[0] != content) {
            shown[0] = content
            state.requestScrollToItem(0)
        }
    }
    return state
}

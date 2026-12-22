package app.ultraviolet.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.channels.Contact
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.twitch.helix.Category
import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.ui.common.rememberStreamGrid
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.follow.ChannelRef
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.login.GuestLoginRow
import app.ultraviolet.ui.theme.LiveRed
import app.ultraviolet.ui.common.StreamGrid
import coil3.compose.AsyncImage

/**
 * Browse, one [section] at a time: top categories and top live streams, recommendations, or the user's network.
 * Search (and a tag search) sits on top of each and replaces the section's list while in use.
 */
@Composable
fun BrowsePage(
    vm: BrowseViewModel,
    follow: FollowActionsViewModel,
    section: HomeSection,
    focusSearch: Int,
    contentPadding: PaddingValues,
    /** The search box is shown (the header's search button); it also stays while it holds text. */
    searchOpen: Boolean = true,
    onCloseSearch: () -> Unit = {},
    openChannel: (String) -> Unit,
    openCategory: (Category) -> Unit,
    onTag: (String) -> Unit,
    onUnfollowRequest: (ChannelRef) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val openProfile = app.ultraviolet.ui.nav.LocalAppActions.current.openProfile
    val saved by follow.savedIds.collectAsStateWithLifecycle()
    val changes by follow.changes.collectAsStateWithLifecycle()
    val focus = androidx.compose.runtime.remember { FocusRequester() }
    LaunchedEffect(searchOpen) { if (searchOpen) vm.loadCreator() }
    LaunchedEffect(focusSearch) { if (focusSearch > 0) runCatching { focus.requestFocus() } }

    val card: LazyGridScope.(List<Stream>, String) -> Unit = { streams, prefix ->
        items(streams, key = { prefix + it.id }) { s ->
            StreamCard(
                modifier = Modifier.animateItem(),
                stream = s,
                followed = changes[s.userId],
                saved = s.userId in saved,
                follow = follow,
                onClick = { openChannel(s.userLogin) },
                onTag = onTag,
                onUnfollowRequest = onUnfollowRequest,
            )
        }
    }

    val quickFilters by vm.quickFilters.collectAsStateWithLifecycle()
    var editingFilters by remember { mutableStateOf(false) }
    if (editingFilters) {
        QuickFiltersDialog(quickFilters, onAdd = vm::addQuickFilter, onRemove = vm::removeQuickFilter, onReset = vm::resetQuickFilters, onDismiss = { editingFilters = false })
    }
    val pinch = rememberStreamGrid()
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { Thumbnails.refresh(); vm.refresh() },
        modifier = Modifier.fillMaxSize(),
    ) {
        StreamGrid(pinch, contentPadding) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "search") {
                Column {
                    if (searchOpen || state.query.isNotEmpty()) OutlinedTextField(
                        value = state.query,
                        onValueChange = vm::search,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        placeholder = { Text(stringResource(if (vm.loggedIn) R.string.nav_search_hint else R.string.open_channel_hint)) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = {
                            // Clears the text; with nothing typed, closes the box.
                            IconButton(onClick = { if (state.query.isNotEmpty()) vm.search("") else onCloseSearch() }) {
                                Icon(Icons.Default.Clear, stringResource(R.string.nav_clear))
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            SavedChannels.parseLogins(state.query).singleOrNull()?.let { login ->
                                vm.openTyped(login) { l, live -> if (live) openChannel(l) else openProfile(l) }
                            }
                        }),
                    )
                    if (state.searching || state.tagLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                    if (state.query.isBlank()) {
                        QuickFilterRow(
                            quickFilters, state.tag,
                            onPick = vm::searchTag, onClear = vm::clearTag, onEdit = { editingFilters = true },
                            modifier = Modifier.padding(top = if (searchOpen) 8.dp else 0.dp),
                        )
                    }
                    // A tag picked elsewhere (a card's tag) that isn't a quick filter still shows, with its ✕.
                    state.tag?.takeIf { t -> quickFilters.none { it.equals(t, ignoreCase = true) } }?.let { TagFilterBar(it, onClear = vm::clearTag, Modifier.padding(top = 8.dp)) }
                }
            }
            state.error?.let { error ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "error") { Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.animateItem()) }
            }
            state.tag?.let { tag ->
                // Live streams with the tag (TagSearch.kt), replacing the page while the tag is picked.
                val results = state.tagResults
                if (results != null) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "tagNote") {
                        Hint(tagNote(results), Modifier.animateItem())
                    }
                    card(results.streams, "tag:")
                }
                if (results == null && !state.tagLoading) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "tagNone") { Hint(stringResource(R.string.motion_tag_none, tag)) }
                }
                return@StreamGrid
            }
            // The app creator's channel, first until something else is typed (ChannelRanking.pinsCreator).
            state.creator?.takeIf { searchOpen || state.query.isNotEmpty() }?.let { c ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "creator") {
                    SearchRow(c, onClick = { if (c.isLive) openChannel(c.login) else openProfile(c.login) }, Modifier.animateItem(), creator = true)
                }
            }
            if (state.query.isNotBlank()) {
                if (!vm.loggedIn) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "guestSearch") { GuestLoginRow(stringResource(R.string.nav_search_guest)) }
                }
                if (state.searchCategories.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "searchCategories") { CategoryRow(state.searchCategories, openCategory, Modifier.animateItem()) }
                }
                items(state.searchChannels, key = { "sc:" + it.id }, span = { GridItemSpan(maxLineSpan) }) { c ->
                    // Live: the stream; offline: the channel's page.
                    SearchRow(c, onClick = { if (c.isLive) openChannel(c.login) else openProfile(c.login) }, Modifier.animateItem(), verified = c.id in state.verified)
                }
                if (state.nothingFound) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "searchNone") { Hint(stringResource(R.string.start_search_none, state.query.trim())) }
                }
                return@StreamGrid
            }
            when (section) {
                HomeSection.Recommendations -> {
                    if (state.recommended.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "recommendedTitle") {
                            SectionTitle(stringResource(R.string.nav_recommended), stringResource(R.string.nav_recommended_from, state.recommendedFrom.joinToString()), Modifier.animateItem())
                        }
                        card(state.recommended, "r:")
                    } else if (state.loadedAtMs > 0) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "recommendedNone") { Hint(stringResource(R.string.recommendations_empty)) }
                    }
                }
                HomeSection.Networking -> {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "networkHint") { Hint(stringResource(R.string.network_hint)) }
                    val entries = state.network.orEmpty()
                    if (state.network != null && entries.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "networkEmpty") { Hint(stringResource(R.string.network_empty)) }
                    }
                    card(entries.mapNotNull { it.stream }, "n:")
                    items(entries.filter { it.stream == null }, key = { "no:" + it.contact.id }, span = { GridItemSpan(maxLineSpan) }) { e ->
                        NetworkRow(e.contact, follow, onClick = { openProfile(e.contact.login) }, Modifier.animateItem())
                    }
                }
                else -> {
                    state.categories?.takeIf { it.isNotEmpty() }?.let { categories ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "categories") {
                            Column(Modifier.animateItem()) {
                                SectionTitle(stringResource(R.string.nav_top_categories), null)
                                CategoryGrid(categories, openCategory)
                            }
                        }
                    }
                    if (!vm.loggedIn) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "guestBrowse") { GuestLoginRow(stringResource(R.string.nav_browse_guest)) }
                    }
                    state.topStreams?.let { streams ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "topTitle") { SectionTitle(stringResource(R.string.nav_top_streams), null, Modifier.animateItem()) }
                        if (streams.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "topEmpty") { Hint(stringResource(R.string.nothing_here)) }
                        card(streams, "s:")
                        // A tip, last of all (ui/onboarding); nothing when tips are off.
                        item(span = { GridItemSpan(maxLineSpan) }, key = "tip") { app.ultraviolet.ui.onboarding.TipCard(!vm.loggedIn, Modifier.animateItem()) }
                    }
                }
            }
        }
    }
}

private val TILE_WIDTH = 96.dp
private val TILE_GAP = 10.dp

/**
 * Categories as box art in rows that wrap (Browse › Top Categories), spread across the full width: as many columns as
 * fit with [TILE_GAP] between them, the space left over shared out between the columns, so the first column lines up
 * with the title and the last with the right edge (it all sat on the right, e.g. three per row in portrait). Every row
 * is centred on the screen: the pixels rounding leaves over go to both sides, and a last, shorter row sits in the
 * middle with the same gaps. Worked out in pixels, as the row rounds tiles and gaps, so the count always fits.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryGrid(categories: List<Category>, onClick: (Category) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        val (columns, gap) = with(LocalDensity.current) {
            val tile = TILE_WIDTH.roundToPx()
            val minGap = TILE_GAP.roundToPx()
            val columns = ((constraints.maxWidth + minGap) / (tile + minGap)).coerceAtLeast(1)
            val gap = if (columns > 1) (constraints.maxWidth - columns * tile) / (columns - 1) else minGap
            columns to gap.toDp()
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(TILE_GAP),
            maxItemsInEachRow = columns,
            modifier = Modifier.fillMaxWidth(),
        ) {
            categories.forEach { c -> CategoryTile(c, onClick) }
        }
    }
}

@Composable
private fun CategoryTile(c: Category, onClick: (Category) -> Unit) {
    Column(Modifier.width(TILE_WIDTH).clip(RoundedCornerShape(8.dp)).clickable { onClick(c) }) {
        AsyncImage(
            rememberCrossfadeImage(c.boxArt(144, 192)), c.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
        )
        Text(
            c.name, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
    }
}

/** An offline Networking contact: avatar, name and why they're listed. */
@Composable
private fun NetworkRow(c: Contact, follow: FollowActionsViewModel, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val avatars by follow.avatarUrls.collectAsStateWithLifecycle()
    LaunchedEffect(c.id) { follow.wantAvatar(c.id, c.login) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(rememberCrossfadeImage(avatars[c.id]), null, Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(c.displayName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val why = listOfNotNull(
                stringResource(R.string.network_replies, c.replies).takeIf { c.replies > 0 },
                stringResource(R.string.network_raided_you, c.raidsIn).takeIf { c.raidsIn > 0 },
                stringResource(R.string.network_you_raided, c.raidsOut).takeIf { c.raidsOut > 0 },
            ).joinToString(" · ")
            Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun tagNote(results: TagResults): String = when {
    results.streams.isEmpty() -> stringResource(R.string.motion_tag_none, results.tag)
    results.source == TagSource.Directory && results.more -> pluralStringResource(R.plurals.motion_tag_top, results.streams.size, results.streams.size)
    results.source == TagSource.Directory -> stringResource(R.string.motion_tag_all)
    results.source == TagSource.ChannelSearch -> stringResource(R.string.motion_tag_from_search)
    else -> stringResource(R.string.motion_tag_from_loaded)
}

@Composable
private fun SectionTitle(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
fun CategoryRow(categories: List<Category>, onClick: (Category) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier.padding(top = 6.dp)) {
        items(categories, key = { it.id }) { c -> CategoryTile(c, onClick) }
    }
}

/** A channel found: [verified] adds the Partner tick, [creator] the "App developer" badge. */
@Composable
private fun SearchRow(c: ChannelSearchResult, onClick: () -> Unit, modifier: Modifier = Modifier, verified: Boolean = false, creator: Boolean = false) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(rememberCrossfadeImage(c.thumbnailUrl), null, Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(c.displayName, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (verified) Icon(Icons.Default.Verified, stringResource(R.string.profile_partner), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                if (creator) {
                    Text(
                        stringResource(R.string.creator_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            val line = listOf(c.gameName, c.title).filter { it.isNotBlank() }.joinToString(" · ")
            if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (c.isLive) {
            Text(
                stringResource(R.string.live),
                style = MaterialTheme.typography.labelSmall,
                color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(LiveRed).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

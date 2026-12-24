package app.ultraviolet.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelGroup
import app.ultraviolet.ui.common.ChipChoices
import app.ultraviolet.ui.common.ChipRow
import app.ultraviolet.ui.common.EdgeRow
import app.ultraviolet.ui.common.EmptyState
import app.ultraviolet.ui.common.SectionTitle
import java.util.Locale

/** The buttons on top of the Following page: catching up, sorting and filtering, finding, and the user's groups. */
@Composable
fun FollowingBar(
    section: HomeSection,
    order: FollowingOrder,
    filter: FollowingFilter,
    groups: List<ChannelGroup>,
    finding: Boolean,
    /** Null: nothing to catch up on here (guests, other sections). */
    onCatchUp: (() -> Unit)?,
    onSheet: () -> Unit,
    onFind: () -> Unit,
    /** A group's ID, or null for all channels. */
    onGroup: (String?) -> Unit,
    onEditGroups: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EdgeRow(modifier) {
        if (onCatchUp != null) {
            item("catchUp") {
                AssistChip(onClick = onCatchUp, label = { Text(stringResource(R.string.catch_up)) }, leadingIcon = { ChipIcon(Icons.Default.AutoAwesomeMotion) })
            }
        }
        if (section != HomeSection.Activity) {
            item("sort") {
                val picked = if (section == HomeSection.Live) filter.picked else 0
                val sort = stringResource(if (section == HomeSection.Live) order.live.label else order.offline.label)
                val says = stringResource(R.string.following_sort_button, sort)
                FilterChip(
                    selected = picked > 0,
                    onClick = onSheet,
                    label = { Text(if (picked > 0) stringResource(R.string.following_choice_count, sort, picked) else sort) },
                    leadingIcon = { ChipIcon(Icons.Default.Tune) },
                    modifier = Modifier.semantics { contentDescription = says },
                )
            }
            item("find") {
                FilterChip(selected = finding, onClick = onFind, label = { Text(stringResource(R.string.following_find)) }, leadingIcon = { ChipIcon(Icons.Default.Search) })
            }
        }
        items(groups, key = { "group:" + it.id }) { g ->
            val on = filter.group == g.id
            FilterChip(selected = on, onClick = { onGroup(if (on) null else g.id) }, label = { Text(g.name) })
        }
        item("editGroups") {
            AssistChip(
                onClick = onEditGroups,
                label = { Text(stringResource(if (groups.isEmpty()) R.string.following_new_group else R.string.following_edit_groups)) },
                leadingIcon = { ChipIcon(if (groups.isEmpty()) Icons.Default.Add else Icons.Default.Edit) },
            )
        }
    }
}

@Composable
private fun ChipIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) = Icon(icon, null, Modifier.size(18.dp))

/**
 * The box under the buttons that narrows the list down while typing; ✕ closes it. [focus]: it was opened here, so the
 * keyboard comes with it.
 */
@Composable
fun FollowingFindField(text: String, focus: Boolean, offline: Boolean, onText: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    // Its own copy: the field's text must never wait for the list.
    var typed by rememberSaveable { mutableStateOf(text) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(text) { if (!focused) typed = text } // typed in, or cleared, in another section
    val requester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // The keyboard comes for a box just opened, not for one scrolled back into view.
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (focus && !opened) runCatching { requester.requestFocus() }
        opened = true
    }
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it.take(60); onText(typed) },
        placeholder = { Text(stringResource(if (offline) R.string.following_find_hint_offline else R.string.following_find_hint)) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.following_find_clear)) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { focused = it.isFocused },
    )
}

/** While something is picked: how much of the list shows, and the way back to all of it. */
@Composable
fun FollowingFilterNote(shown: Int, all: Int, onShowAll: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.following_showing, shown, all),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onShowAll) { Text(stringResource(R.string.following_show_all)) }
    }
}

/** There are channels, but none that fit the filter. */
@Composable
fun FollowingNoneMatch(@StringRes text: Int, onShowAll: () -> Unit, modifier: Modifier = Modifier) =
    EmptyState(Icons.Default.SearchOff, stringResource(R.string.following_none_match_title), stringResource(text), modifier) {
        OutlinedButton(onClick = onShowAll) { Text(stringResource(R.string.following_show_all)) }
    }

/** Header over a [FollowingPart]; the channels left over have one only when they come after others. */
@Composable
fun FollowingPartTitle(title: String?, count: Int, modifier: Modifier = Modifier) = SectionTitle(
    stringResource(R.string.following_choice_count, title ?: stringResource(R.string.following_rest), count),
    modifier.padding(top = 4.dp),
)

/** Sorting and headers for [section], and for the live channels which categories and languages to show. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowingSheet(
    section: HomeSection,
    order: FollowingOrder,
    filter: FollowingFilter,
    feed: FollowingFeed?,
    hasGroups: Boolean,
    onOrder: (FollowingOrder) -> Unit,
    onFilter: (FollowingFilter) -> Unit,
    onEditGroups: () -> Unit,
    onDismiss: () -> Unit,
) {
    val live = section == HomeSection.Live
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.following_sheet_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
            SheetTitle(if (live) R.string.following_sort_live else R.string.following_sort_offline)
            if (live) {
                ChipChoices(LiveSort.entries, order.live, { onOrder(order.copy(live = it)) }) { stringResource(it.label) }
            } else {
                ChipChoices(OfflineSort.entries, order.offline, { onOrder(order.copy(offline = it)) }) { stringResource(it.label) }
            }
            SheetTitle(R.string.following_group_by)
            // Offline channels have no category: grouped by that, they are one list.
            val groupings = if (live) FollowingGrouping.entries else listOf(FollowingGrouping.None, FollowingGrouping.Groups)
            val grouping = order.grouping.takeIf { it in groupings } ?: FollowingGrouping.None
            ChipChoices(groupings, grouping, { onOrder(order.copy(grouping = it)) }) { stringResource(it.label) }
            if (grouping == FollowingGrouping.Groups) {
                Text(
                    stringResource(if (hasGroups) R.string.following_group_note else R.string.following_group_note_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                TextButton(onClick = onEditGroups, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(if (hasGroups) R.string.following_edit_groups else R.string.following_new_group))
                }
            }
            if (live && feed != null) {
                val categories = remember(feed, filter.categories) { FollowingView.categories(feed, filter.categories) }
                val languages = remember(feed, filter.languages) { FollowingView.languages(feed, filter.languages) }
                if (categories.size > 1 || filter.categories.isNotEmpty()) {
                    SheetTitle(R.string.following_categories)
                    ChoiceChips(categories, filter.categories, { it }) { onFilter(filter.copy(categories = it)) }
                }
                if (languages.size > 1 || filter.languages.isNotEmpty()) {
                    SheetTitle(R.string.following_languages)
                    ChoiceChips(languages, filter.languages, { languageName(it) }) { onFilter(filter.copy(languages = it)) }
                }
            }
        }
    }
}

@Composable
private fun SheetTitle(@StringRes title: Int) =
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))

/** [choices] to tick, the first [FEW] until "N more" is tapped (picked ones always show). */
@Composable
private fun ChoiceChips(choices: List<FilterChoice>, picked: Set<String>, name: @Composable (String) -> String, onPicked: (Set<String>) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all || choices.size <= FEW + 1) choices else choices.filterIndexed { i, c -> i < FEW || c.value in picked }
    ChipRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        shown.forEach { c ->
            val on = c.value in picked
            FilterChip(
                selected = on,
                onClick = { onPicked(if (on) picked - c.value else picked + c.value) },
                label = { Text(stringResource(R.string.following_choice_count, name(c.value), c.count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
        if (shown.size < choices.size) {
            AssistChip(onClick = { all = true }, label = { Text(stringResource(R.string.following_choices_more, choices.size - shown.size)) })
        }
    }
}

private const val FEW = 10

@Composable
private fun languageName(code: String): String {
    if (code == "other") return stringResource(R.string.following_language_other)
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    return Locale.forLanguageTag(code).getDisplayLanguage(locale).ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
}

private val LiveSort.label: Int
    @StringRes get() = when (this) {
        LiveSort.MostViewers -> R.string.following_sort_most_viewers
        LiveSort.FewestViewers -> R.string.following_sort_fewest_viewers
        LiveSort.JustStarted -> R.string.following_sort_just_started
        LiveSort.LiveLongest -> R.string.following_sort_live_longest
        LiveSort.MostWatched -> R.string.following_sort_most_watched
        LiveSort.Name -> R.string.following_sort_name
        LiveSort.Category -> R.string.following_sort_category
    }

private val OfflineSort.label: Int
    @StringRes get() = when (this) {
        OfflineSort.LastLive -> R.string.following_sort_last_live
        OfflineSort.MostWatched -> R.string.following_sort_most_watched
        OfflineSort.Name -> R.string.following_sort_name
    }

private val FollowingGrouping.label: Int
    @StringRes get() = when (this) {
        FollowingGrouping.None -> R.string.following_group_none
        FollowingGrouping.Groups -> R.string.following_group_groups
        FollowingGrouping.Category -> R.string.following_group_category
    }

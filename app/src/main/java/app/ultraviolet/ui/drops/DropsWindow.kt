package app.ultraviolet.ui.drops

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.drops.ChannelDrop
import app.ultraviolet.drops.DropNote
import app.ultraviolet.drops.Drops
import app.ultraviolet.drops.DropsSettings
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.twitch.gql.DropCampaign
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.gql.TimedDrop
import app.ultraviolet.twitch.helix.sizedBoxArt
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.parseHexColor
import app.ultraviolet.ui.mod.relativeTime
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.settings.SwitchRow
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Twitch's drops colour (progress bars, icons). */
private val DropColor = parseHexColor(Drops.DROP_COLOR) ?: Color(0xFF00C7AC)

@HiltViewModel
class DropsViewModel @Inject constructor(
    val drops: Drops,
    private val playback: PlaybackSettings,
    autoLurk: app.ultraviolet.streaks.AutoLurk,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    val settings: StateFlow<DropsSettings> = drops.prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, DropsSettings())
    /** Minutes watched are reported to Twitch (that's what makes drops progress in the app). */
    val reporting: StateFlow<Boolean> = playback.prefs.map { it.reportMinutesWatched }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setAutoClaim(on: Boolean) = viewModelScope.launch { drops.prefs.setAutoClaim(on) }
    fun setNotify(on: Boolean) = viewModelScope.launch { drops.prefs.setNotify(on) }
    fun setChatNotices(on: Boolean) = viewModelScope.launch { drops.prefs.setChatNotices(on) }
    fun setReporting(on: Boolean) = viewModelScope.launch { playback.setReportMinutesWatched(on) }

    /** Auto-lurk is on (farming needs it). */
    val autoLurkOn: StateFlow<Boolean> = autoLurk.prefs.map { it.enabled }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setLinkReminders(on: Boolean) = viewModelScope.launch { drops.prefs.setLinkReminders(on) }

    fun setFarm(on: Boolean) = viewModelScope.launch {
        drops.prefs.setFarm(on)
        // The check that starts the lurk runs from now on (and once right away).
        if (on) {
            app.ultraviolet.streaks.StreakWorker.schedule(context, true)
            app.ultraviolet.streaks.StreakWorker.runSoon(context)
        }
    }
}

/**
 * The drops window, over whatever screen is open (home menu, the bar under a chat, a notification): what happened
 * (claimed, ready), drops to claim, campaigns in progress with a bar per drop, other running campaigns, rewards
 * received, and how drops are handled. Placed once, in AppNav.
 */
@Composable
fun DropsHost(vm: DropsViewModel = hiltViewModel()) {
    val open by vm.drops.open.collectAsStateWithLifecycle()
    if (open) {
        Dialog(
            onDismissRequest = vm.drops::closeWindow,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    DropsContent(vm)
                }
            }
        }
    }
    val reminder by vm.drops.linkReminder.collectAsStateWithLifecycle()
    reminder?.let { LinkReminder(it, vm.drops) }
}

/**
 * A campaign's drops can't be claimed until the game account is linked: link it (opens the game's link page), hide
 * the campaign so its drops stop showing, skip every link reminder until the app starts again, or turn link
 * reminders off (after a confirmation; the Drops window's switch brings them back). Dismissed, it asks again about
 * this campaign the next time the app starts.
 */
@Composable
private fun LinkReminder(c: DropCampaign, drops: Drops) {
    val context = LocalContext.current
    var confirmOff by remember { mutableStateOf(false) }
    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text(stringResource(R.string.drops_link_off_title)) },
            text = { Text(stringResource(R.string.drops_link_off_text)) },
            confirmButton = { TextButton(onClick = drops::stopLinkReminders) { Text(stringResource(R.string.drops_link_off_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text(stringResource(R.string.drops_link_off_cancel)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = { drops.remindLater(c) },
        icon = { Icon(Icons.Default.Redeem, null, tint = DropColor) },
        title = { Text(stringResource(R.string.drops_link_title, c.gameName.ifBlank { c.name })) },
        text = { Text(stringResource(R.string.drops_link_text, c.name)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = {
                    drops.remindLater(c)
                    Browser.open(context, c.linkUrl ?: DropsGql.INVENTORY_PAGE)
                }) { Text(stringResource(R.string.drops_link_account)) }
                TextButton(onClick = { drops.hideCampaign(c) }) { Text(stringResource(R.string.drops_link_hide)) }
                TextButton(onClick = drops::remindAllLater) { Text(stringResource(R.string.drops_link_later)) }
                TextButton(onClick = { confirmOff = true }) { Text(stringResource(R.string.drops_link_never)) }
            }
        },
    )
}

@Composable
private fun DropsContent(vm: DropsViewModel) {
    val drops = vm.drops
    val view by drops.view.collectAsStateWithLifecycle()
    val loading by drops.loading.collectAsStateWithLifecycle()
    val problem by drops.problem.collectAsStateWithLifecycle()
    val notes by drops.notes.collectAsStateWithLifecycle()
    val claiming by drops.claiming.collectAsStateWithLifecycle()
    val hasLogin by drops.hasLogin.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val reporting by vm.reporting.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = LocalAppActions.current

    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.drops_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        IconButton(onClick = { drops.refresh() }, enabled = hasLogin && !loading) { Icon(Icons.Default.Refresh, stringResource(R.string.drops_refresh)) }
        IconButton(onClick = drops::closeWindow) { Icon(Icons.Default.Close, stringResource(R.string.drops_close)) }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (!hasLogin) {
            item {
                Hint(stringResource(R.string.drops_need_web_login))
                TextButton(onClick = { drops.closeWindow(); actions.openWebLogin() }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.drops_web_login))
                }
            }
        } else if (!reporting) {
            item { Hint(stringResource(R.string.drops_not_reporting)) }
        }
        problem?.let { item { Hint(stringResource(it)) } }

        // What happened lately (the "notifications").
        if (notes.isNotEmpty()) {
            header(R.string.drops_section_notes) {
                TextButton(onClick = drops::clearNotes) { Text(stringResource(R.string.drops_clear)) }
            }
            items(notes, key = { "note:" + it.id }) { NoteRow(it) }
        }

        val inv = view
        val ready = inv?.claimable.orEmpty()
        if (ready.isNotEmpty()) {
            header(R.string.drops_section_ready) {
                if (ready.size > 1) TextButton(onClick = drops::claimAll) { Text(stringResource(R.string.drops_claim_all)) }
            }
            items(ready, key = { "ready:${it.first.id}:" + it.second.id }) { (c, d) ->
                DropRow(c, d, claiming = d.id in claiming, onClaim = { drops.claimNow(c, d) })
            }
        }

        val inProgress = inv?.inProgress.orEmpty()
        if (inProgress.isNotEmpty()) {
            header(R.string.drops_section_progress)
            inProgress.forEach { c ->
                item(key = "campaign:" + c.id) {
                    CampaignHeader(c, onFind = c.gameId?.let { id -> { drops.closeWindow(); actions.openCategory(id, c.gameName) } }, onHide = { drops.hideCampaign(c) })
                }
                items(c.drops, key = { "drop:${c.id}:" + it.id }) { d ->
                    DropRow(c, d, claiming = d.id in claiming, onClaim = { drops.claimNow(c, d) })
                }
            }
        } else if (inv != null) {
            item { Hint(stringResource(R.string.drops_none_in_progress)) }
        }

        val available = inv?.available.orEmpty()
        if (available.isNotEmpty()) {
            header(R.string.drops_section_available)
            items(available, key = { "available:" + it.id }) { c ->
                CampaignHeader(c, onFind = c.gameId?.let { id -> { drops.closeWindow(); actions.openCategory(id, c.gameName) } })
            }
        }

        val earned = inv?.earned.orEmpty().take(MAX_EARNED)
        if (earned.isNotEmpty()) {
            header(R.string.drops_section_earned)
            items(earned, key = { "earned:" + it.id }) { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RewardImage(e.imageUrl)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(e.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        e.awardedAtMillis?.let {
                            Text(
                                relativeTime(it),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // How drops are handled.
        header(R.string.drops_section_settings)
        item {
            SwitchRow(stringResource(R.string.drops_auto_claim), stringResource(R.string.drops_auto_claim_summary), settings.autoClaim, vm::setAutoClaim)
            SwitchRow(stringResource(R.string.drops_notify), stringResource(R.string.drops_notify_summary), settings.notify, vm::setNotify)
            SwitchRow(stringResource(R.string.drops_chat), stringResource(R.string.drops_chat_summary), settings.chatNotices, vm::setChatNotices)
            SwitchRow(stringResource(R.string.minutes_watched), stringResource(R.string.drops_reporting_summary), reporting, vm::setReporting)
            SwitchRow(stringResource(R.string.drops_farm), stringResource(R.string.drops_farm_summary), settings.farm, vm::setFarm)
            SwitchRow(stringResource(R.string.drops_link_reminders), stringResource(R.string.drops_link_reminders_summary), settings.linkReminders, vm::setLinkReminders)
            val autoLurkOn by vm.autoLurkOn.collectAsStateWithLifecycle()
            if (settings.farm && !autoLurkOn) {
                Text(
                    stringResource(R.string.drops_farm_needs_autolurk),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            TextButton(onClick = { Browser.open(context, DropsGql.INVENTORY_PAGE) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.drops_open_twitch))
            }
            val hiddenCount by drops.hiddenCount.collectAsStateWithLifecycle()
            if (hiddenCount > 0) {
                TextButton(onClick = drops::showHidden, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(pluralStringResource(R.plurals.drops_show_hidden, hiddenCount, hiddenCount))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun LazyListScope.header(title: Int, action: (@Composable () -> Unit)? = null) {
    item(key = "header:$title") {
        Column {
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                action?.invoke()
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun NoteRow(note: DropNote) {
    val text = stringResource(note.textRes, note.dropName)
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth()
            .then(if (note.kind == DropNote.Kind.ClaimOnTwitch) Modifier.clickable { Browser.open(context, DropsGql.INVENTORY_PAGE) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RewardImage(note.imageUrl)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (note.read) FontWeight.Normal else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val sub = listOf(note.gameName, relativeTime(note.atMs)).filter { it.isNotBlank() }.joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!note.read) Spacer(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(DropColor))
    }
}

@Composable
private fun CampaignHeader(c: DropCampaign, onFind: (() -> Unit)?, onHide: (() -> Unit)? = null) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(c.gameBoxArtUrl?.let { sizedBoxArt(it, 52, 72) }, null, Modifier.size(width = 39.dp, height = 52.dp).clip(RoundedCornerShape(4.dp)))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(c.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val ends = c.endAtMillis?.let { stringResource(R.string.drops_ends, relativeTime(it)) }
            Text(
                listOfNotNull(c.gameName.ifBlank { null }, ends).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!c.canClaim) {
                Text(
                    stringResource(R.string.drops_not_linked),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = if (c.linkUrl != null) Modifier.clickable { c.linkUrl?.let { Browser.open(context, it) } } else Modifier,
                )
                if (onHide != null) {
                    TextButton(onClick = onHide) { Text(stringResource(R.string.drops_link_hide)) }
                }
            }
        }
        if (onFind != null) TextButton(onClick = onFind) { Text(stringResource(R.string.drops_find_streams)) }
    }
}

@Composable
private fun DropRow(c: DropCampaign, d: TimedDrop, claiming: Boolean, onClaim: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RewardImage(d.imageUrl)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(d.name.ifBlank { c.name }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { d.fraction },
                color = DropColor,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            )
            Text(
                when {
                    d.claimed -> stringResource(R.string.drops_claimed)
                    d.preconditionsMet == false -> stringResource(R.string.drops_waits_for_earlier)
                    else -> minutesText(d.currentMinutes, d.requiredMinutes)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            d.claimed -> Icon(Icons.Default.CheckCircle, stringResource(R.string.drops_claimed), Modifier.padding(start = 8.dp).size(20.dp), tint = DropColor)
            claiming -> CircularProgressIndicator(Modifier.padding(start = 12.dp).size(20.dp), strokeWidth = 2.dp)
            d.claimable && c.canClaim -> Button(onClick = onClaim, modifier = Modifier.padding(start = 8.dp)) { Text(stringResource(R.string.drops_claim)) }
        }
    }
}

@Composable
private fun minutesText(current: Int, required: Int): String {
    val left = (required - current).coerceAtLeast(0)
    return if (left == 0) stringResource(R.string.drops_minutes_done, required)
    else pluralStringResource(R.plurals.drops_minutes, required, current, required) + " · " + pluralStringResource(R.plurals.drops_minutes_left, left, left)
}

@Composable
private fun RewardImage(url: String?) {
    if (url != null) {
        AsyncImage(url, null, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
    } else {
        Icon(Icons.Default.Redeem, null, Modifier.size(40.dp).padding(8.dp), tint = DropColor)
    }
}

/** The home screen menu's Drops entry, with how many things wait there. */
@Composable
fun DropsMenuItem(vm: DropsViewModel = hiltViewModel(), close: () -> Unit) {
    val badge by vm.drops.badge.collectAsStateWithLifecycle()
    AppMenuItem(
        text = { Text(stringResource(R.string.drops_title) + if (badge > 0) " ($badge)" else "") },
        leadingIcon = { Icon(Icons.Default.Redeem, null) },
        onClick = { close(); vm.drops.openWindow() },
    )
}

@HiltViewModel
class DropBarViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val directory: ChannelDirectory,
    val drops: Drops,
) : ViewModel() {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val channelId = MutableStateFlow<String?>(null)

    /**
     * What this channel earns. While the bar is shown (and briefly after), Twitch is asked now and every few minutes;
     * progress events update it in between.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val drop: StateFlow<ChannelDrop?> = channelId.flatMapLatest { id ->
        if (id == null) emptyFlow() else kotlinx.coroutines.flow.channelFlow {
            launch {
                while (true) {
                    drops.readSession(id)
                    delay(SESSION_EVERY_MS)
                }
            }
            drops.channelDrop(id).collect { send(it) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Drops earned anywhere and not claimed yet (shown when this channel earns none). */
    val waiting: StateFlow<Int> = drops.view.map { it?.claimable?.size ?: 0 }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        viewModelScope.launch {
            channelId.value = runCatching { directory.user(login)?.id }.getOrNull() ?: return@launch
        }
    }

    private companion object {
        const val SESSION_EVERY_MS = 5 * 60_000L
    }
}

/**
 * The bar under a channel's chat: the drop this channel earns (name, progress bar, minutes; Claim once earned), or
 * how many drops wait to be claimed. Nothing without either. A tap opens the Drops window.
 */
@Composable
fun DropProgressBar(vm: DropBarViewModel = hiltViewModel()) {
    val drop by vm.drop.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val claiming by vm.drops.claiming.collectAsStateWithLifecycle()
    val d = drop
    if (d == null && waiting == 0) return
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClickLabel = stringResource(R.string.drops_title)) { vm.drops.openWindow() }
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Redeem, null, Modifier.size(16.dp), tint = DropColor)
            Spacer(Modifier.width(6.dp))
            val title = when {
                d == null -> pluralStringResource(R.plurals.drops_waiting, waiting, waiting)
                d.drop != null -> d.drop?.name?.ifBlank { null } ?: d.campaign?.name.orEmpty()
                else -> stringResource(R.string.drops_this_channel)
            }
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (d != null) {
                Text(
                    if (d.claimable) stringResource(R.string.drops_ready) else stringResource(R.string.drops_minutes_short, d.currentMinutes, d.requiredMinutes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
            val c = d?.campaign
            val dd = d?.drop
            when {
                c != null && dd != null && dd.id in claiming -> CircularProgressIndicator(Modifier.padding(horizontal = 10.dp).size(16.dp), strokeWidth = 2.dp)
                c != null && dd != null && dd.claimable -> TextButton(onClick = { vm.drops.claimNow(c, dd) }) { Text(stringResource(R.string.drops_claim)) }
                d == null -> TextButton(onClick = vm.drops::claimAll) { Text(stringResource(R.string.drops_claim_all)) }
            }
        }
        if (d != null) {
            LinearProgressIndicator(
                progress = { if (d.claimable) 1f else d.fraction },
                color = DropColor,
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 2.dp, bottom = 2.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
            )
        }
    }
}

private const val MAX_EARNED = 20

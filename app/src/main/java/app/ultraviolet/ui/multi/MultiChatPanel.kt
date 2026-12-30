package app.ultraviolet.ui.multi

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.chat.SlowMode
import app.ultraviolet.emotes.EmotePickerSheet
import app.ultraviolet.settings.FoldPart
import app.ultraviolet.ui.channel.ChatDecor
import app.ultraviolet.ui.channel.ChatList
import app.ultraviolet.ui.channel.ChatStatus
import app.ultraviolet.ui.channel.EventBarsPeek
import app.ultraviolet.ui.channel.FoldDrag
import app.ultraviolet.ui.channel.Foldable
import app.ultraviolet.ui.channel.EmoteSuggestionRow
import app.ultraviolet.ui.channel.SendButton
import app.ultraviolet.ui.channel.inBox
import app.ultraviolet.ui.channel.insertText
import app.ultraviolet.ui.channel.rememberFoldState
import app.ultraviolet.ui.channel.rememberSlowWait
import app.ultraviolet.ui.channel.roomId
import app.ultraviolet.ui.channel.sentMessageKeys
import app.ultraviolet.ui.channel.typed
import app.ultraviolet.ui.channel.waitsForSlowMode
import app.ultraviolet.ui.channel.withWord
import app.ultraviolet.ui.channel.withoutSent
import app.ultraviolet.ui.chat.ChatInsertsEffect
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.events.EventsWindows
import app.ultraviolet.ui.events.SharedEventStrip
import app.ultraviolet.ui.events.StripChannel
import app.ultraviolet.ui.nav.LocalAppActions
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem

/**
 * The multi-view's chat: all channels together (each line with its channel's colour stripe and name, the same colours
 * as the tiles' borders; tap a channel to hide or show it) or one channel at a time (tabs), and a box to write in,
 * sending to the channel picked (the one heard, unless changed).
 */
@Composable
fun MultiChatPanel(tiles: List<TileUi>, modifier: Modifier = Modifier, compact: Boolean = false, vm: MultiChatViewModel = hiltViewModel()) {
    DisposableEffect(vm) {
        vm.setActive(true)
        onDispose { vm.setActive(false) }
    }

    val rooms by vm.rooms.collectAsStateWithLifecycle()
    val setup by vm.setup.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val badges by vm.badges.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var tabs by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(setOf<String>()) }
    var tab by rememberSaveable { mutableStateOf<String?>(null) }
    val heard = setup.logins.getOrNull(setup.audio)
    val current = (tab?.takeIf { t -> rooms.any { it.login == t } } ?: heard ?: rooms.firstOrNull()?.login)

    val idsByLogin = rooms.associate { it.login to it.tag?.id }
    val visibleIds = if (tabs) setOfNotNull(idsByLogin[current]) else rooms.filter { it.login !in hidden }.mapNotNull { it.tag?.id }.toSet()
    val lines = vm.lines
    val shown by remember(visibleIds) {
        derivedStateOf { lines.filter { line -> line.roomId.let { it == null || it in visibleIds } } }
    }
    // Settings › Chat › Clip previews, as in a single stream's chat.
    val clipCards = app.ultraviolet.ui.live.rememberClipPreviewSlot()
    val decor = remember(prefs, rooms, badges, tabs, clipCards) {
        ChatDecor(
            prefs = prefs,
            channelBadges = badges,
            channels = rooms.mapNotNull { it.tag }.associateBy { it.id },
            markAllChannels = !tabs,
            onDismiss = vm::dismiss,
            onMention = if (vm.canSend) ({ m -> vm.inserts.insert("@${m.login} ") }) else null, // guests can't write
            messageExtra = clipCards,
            onTextScale = vm::setTextScale,
            // Tap a name: the viewer card, for the channel the message was written in.
            onUser = vm::openCard,
        )
    }
    val card by vm.card.collectAsStateWithLifecycle()
    card?.let { MultiUserCard(it, vm, decor, badges) }
    app.ultraviolet.ui.mod.CommandQuestionDialog(vm.commandQuestions)
    // "What's on" and the open extension, of whichever channel's page in the strip was tapped.
    val focus by vm.focus.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    rooms.forEach { room ->
        val tag = room.tag ?: return@forEach
        val eventsRoom = events[room.login] ?: return@forEach
        val tile = tiles.firstOrNull { it.login == room.login }
        key(eventsRoom) {
            EventsWindows(
                game = tile?.gameName, live = tile?.status == TileStatus.Playing,
                onPage = if (vm.canSend) ({ purpose -> actions.openSignedInPage(tag.login, tag.id, purpose) }) else null,
                onBits = null, // cheering is in the channel's own chat
                room = eventsRoom,
            )
        }
    }

    Column(modifier.background(MaterialTheme.colorScheme.surface)) {
        // Compact (typing in a short window): no channel chips, so the messages and the box keep the room.
        if (!compact) Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rooms.forEachIndexed { i, room ->
                    val selected = if (tabs) room.login == current else room.login !in hidden
                    val color = multiColor(i)
                    FilterChip(
                        selected = selected,
                        onClick = {
                            if (tabs) tab = room.login
                            else hidden = if (room.login in hidden) hidden - room.login else hidden + room.login
                        },
                        label = { Text(room.name, maxLines = 1) },
                        leadingIcon = { ColorDot(color) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = color.copy(alpha = 0.25f)),
                    )
                }
            }
            IconButton(onClick = { tabs = !tabs }) {
                Icon(
                    if (tabs) Icons.Default.ViewStream else Icons.Default.Tab,
                    stringResource(if (tabs) R.string.multi_chat_together else R.string.multi_chat_tabs),
                )
            }
        }
        if (status is ChatStatus.Reconnecting) {
            Text(
                stringResource(R.string.chat_reconnecting),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        val waits by vm.chatWaits.collectAsStateWithLifecycle()
        app.ultraviolet.ui.chat.ChatWaitPill(waits.filterKeys { it in visibleIds }.values.maxOrNull() ?: 0L, onShowNow = vm::showChatNow)
        // Live banners of the channels shown (polls, predictions, hype trains, pins), each under its channel's name
        // when several are shown; scrolled when they get tall, so the chat keeps most of the room (landscape is short).
        val banners by vm.banners.collectAsStateWithLifecycle()
        val shownBanners = rooms.mapNotNull { r -> r.tag?.takeIf { it.id in visibleIds }?.let { tag -> banners[tag.id]?.let { tag to it } } }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val bannersMax = minOf(BANNERS_MAX, maxHeight * BANNERS_MAX_FRACTION)
            // Folded away by a swipe up and back by one down, as over a single stream's chat; in focus they stay away.
            val bars = rememberFoldState(FoldPart.Bars, FOLDS_KEY, vm.folds, focus)
            val drag = remember(bars) { FoldDrag(bars, null, 0f) }
            val scroll = rememberScrollState()
            val swipes by remember(scroll, bars) { derivedStateOf { scroll.maxValue == 0 || bars.fraction < 1f } }
            val barsUsed by remember(bars, focus) { derivedStateOf { !focus || bars.fraction > 0f } }
            Column(Modifier.fillMaxSize()) {
                if (!compact && barsUsed) {
                    Column(Modifier.fillMaxWidth().heightIn(max = bannersMax).verticalScroll(scroll)) {
                        Foldable(bars, drag, peek = { EventBarsPeek(onExpand = { bars.animateTo(true) }) }, swipes = swipes, peekShown = { if (focus) 0f else 1f }) {
                            Column(Modifier.fillMaxWidth()) {
                                SharedEventStrip(
                                    rooms.mapNotNull { r ->
                                        val tag = r.tag?.takeIf { it.id in visibleIds } ?: return@mapNotNull null
                                        events[r.login]?.let { StripChannel(tag, it, tiles.firstOrNull { t -> t.login == r.login }?.gameId) }
                                    },
                                )
                                shownBanners.forEach { (tag, list) ->
                                    if (visibleIds.size > 1) {
                                        Text(
                                            tag.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tag.color,
                                            modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                                        )
                                    }
                                    app.ultraviolet.ui.live.LiveBannerList(list, vm::dismissBanner, app.ultraviolet.ui.part.PartChannel(tag.id, tag.login))
                                }
                            }
                        }
                    }
                }
                ChatList(shown, emptyMap(), onReply = if (vm.canSend) vm::replyTo else null, modifier = Modifier.weight(1f).fillMaxWidth(), fontSize = 13.sp, decor = decor)
            }
        }
        // Tap an emote: its details, from the room the message was written in.
        app.ultraviolet.emotes.EmoteInfoHost(vm.emotes)
        if (vm.canSend) {
            MultiChatInput(vm, rooms, default = current)
        } else {
            app.ultraviolet.ui.login.GuestLoginRow(
                stringResource(R.string.guest_chat_read_only),
                Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp, end = 4.dp),
            )
        }
    }
}

/** The channel's color, as on its tile's border. */
@Composable
private fun ColorDot(color: Color) = Box(Modifier.size(10.dp).clip(CircleShape).background(color))

@Composable
private fun MultiChatInput(vm: MultiChatViewModel, rooms: List<MultiChatRoom>, default: String?) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    ChatInsertsEffect(vm.inserts) { value = insertText(value, it, MAX_LENGTH) }
    val replyTo by vm.replyTo.collectAsStateWithLifecycle()
    // A reply goes to the channel its message was written in.
    val replyLogin = replyTo?.let(vm::loginOf)

    val target = replyLogin ?: picked?.takeIf { p -> rooms.any { it.login == p } } ?: default
    val index = rooms.indexOfFirst { it.login == target }
    val room = rooms.getOrNull(index)

    // Emotes of the channel being written to (the user's Twitch ones for it and its 7TV/BTTV/FFZ ones): the picker
    // and suggestions for the word being typed, as under a single stream's chat (ChatInput).
    val inputEmotes by vm.inputEmotes.collectAsStateWithLifecycle()
    val emotes = target?.let { inputEmotes[it] }
    var picker by rememberSaveable { mutableStateOf(false) }
    val plainWords by vm.emotes.prefs.suggestPlainWords.collectAsStateWithLifecycle(true)
    if (picker && emotes != null) {
        EmotePickerSheet(
            emotes = emotes,
            onPick = { emote ->
                value = value.withWord(emote.name, value.selection.min, value.selection.max, MAX_LENGTH)
                picker = false
            },
            onDismiss = { picker = false },
        )
    }
    val channelId = room?.tag?.id
    val slow by remember(channelId) { channelId?.let(vm::slowMode) ?: flowOf(SlowMode()) }.collectAsStateWithLifecycle(SlowMode())
    val slowWait = rememberSlowWait(slow)
    val sent by vm.sent.collectAsStateWithLifecycle()
    val send = {
        val to = target
        if (to != null && !sending && value.text.isNotBlank() && !(slowWait > 0 && waitsForSlowMode(value.text))) {
            sending = true
            scope.launch {
                val text = value.text
                try {
                    if (vm.send(to, text)) {
                        val rest = value.withoutSent(text)
                        // Settings › Chat › Keep keyboard open. Before the box is emptied, see ChatInput.
                        if (rest.text.isEmpty() && !vm.prefs.value.keepKeyboardAfterSend) focusManager.clearFocus()
                        value = rest
                        vm.inputEmotes.value[to]?.recordSent(text) // for the picker's Recently / Most used
                    }
                } finally {
                    sending = false
                }
            }
        }
    }
    app.ultraviolet.ui.channel.InputExtra(replyTo?.takeIf { replyLogin != null }?.let { it.login to index }) { (name, at) ->
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.multi_reply_to, name, rooms.getOrNull(at)?.name.orEmpty()),
                style = MaterialTheme.typography.labelMedium,
                color = if (at >= 0) multiColor(at) else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = { vm.replyTo(null) }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
        }
    }
    if (emotes != null) {
        EmoteSuggestionRow(value, emotes, plainWords, MAX_LENGTH, onChange = { value = it }, Modifier.fillMaxWidth().padding(horizontal = 6.dp))
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    // The picker gets at most a share of the row, so a long channel name can't leave the text field a sliver (its
    // placeholder then wrapped a letter a line and the typed text was squeezed out of sight).
    val pickerMax = maxWidth * PICKER_SHARE
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.widthIn(max = pickerMax)) {
            TextButton(onClick = { menu = true }, enabled = replyLogin == null) {
                ColorDot(if (index >= 0) multiColor(index) else Color.Gray)
                Text(
                    room?.name ?: "…",
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppDropdownMenu(menu, onDismissRequest = { menu = false }) {
                rooms.forEachIndexed { i, option ->
                    AppMenuItem(
                        text = { Text(option.name) },
                        leadingIcon = { ColorDot(multiColor(i)) },
                        onClick = { picked = option.login; menu = false },
                    )
                }
            }
        }
        Surface(Modifier.weight(1f), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            OutlinedTextField(
                value = value,
                onValueChange = { value = value.typed(it, emotes, MAX_LENGTH) },
                placeholder = {
                    Text(
                        stringResource(R.string.multi_chat_send_to, room?.name.orEmpty()),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                maxLines = 3,
                leadingIcon = {
                    IconButton(onClick = { picker = true }, enabled = emotes != null) {
                        Icon(Icons.Outlined.EmojiEmotions, stringResource(R.string.emotes_button))
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent, focusedBorderColor = Color.Transparent),
                modifier = Modifier.fillMaxWidth().sentMessageKeys(value.text, sent) { value = inBox(it) },
            )
        }
        SendButton(value.text, sending, slowWait, slow.applies, sent, onSend = { send() }, onPick = { value = inBox(it) }, enabled = target != null)
    }
}
}

private const val MAX_LENGTH = 500
/** The most room the live banners take over the chat, and of its height. */
private val BANNERS_MAX = 180.dp
private const val BANNERS_MAX_FRACTION = 0.4f
/** What the event bars' fold is remembered by while the multi-view is open (no channel has a name like it). */
private const val FOLDS_KEY = "multi-view"
/** The channel picker's most of the input row's width (~144dp in portrait, ~112dp in the 320dp landscape chat). */
private const val PICKER_SHARE = 0.35f

/**
 * The tiles ([content]) and, when [showChat], the chat beside them (landscape) or under them (portrait). While
 * [typing] (keyboard open; the screen is already above it) the streams shrink to give the chat more room: in
 * portrait the chat takes most of what's left, in landscape it drops its channel chips. The input stays visible.
 * One layout for all of it: the tiles stay where they are in the composition (built anew, their videos went black for
 * a moment) and the chat slides in and out beside them.
 */
@Composable
fun MultiChatSplit(tiles: List<TileUi>, showChat: Boolean, landscape: Boolean, typing: Boolean = false, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val open = animateFloatAsState(if (showChat) 1f else 0f, Motion.move(), label = "multiChat")
    val tilesShare = animateFloatAsState(if (typing) TYPING_TILES_WEIGHT else 1f, Motion.move(), label = "multiTiles")
    // Kept until it is all the way out.
    val chatInSight by remember { derivedStateOf { open.value > 0f } }
    Layout(
        content = {
            Box(Modifier.clipToBounds(), content = content)
            if (showChat || chatInSight) MultiChatPanel(tiles, compact = landscape && typing)
        },
        modifier = modifier.clipToBounds(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val chat = measurables.getOrNull(1)
        val chatSize = if (landscape) minOf(CHAT_WIDTH.roundToPx(), width) else (height / (1f + tilesShare.value)).roundToInt()
        val taken = if (chat == null) 0 else (chatSize * open.value).roundToInt()
        val videos = measurables[0].measure(if (landscape) Constraints.fixed(width - taken, height) else Constraints.fixed(width, height - taken))
        // Its full size from the start: it slides in, its lines aren't broken anew on the way.
        val panel = chat?.measure(if (landscape) Constraints.fixed(chatSize, height) else Constraints.fixed(width, chatSize))
        layout(width, height) {
            videos.place(0, 0)
            if (landscape) panel?.place(width - taken, 0) else panel?.place(0, height - taken)
        }
    }
}

/** The chat's width beside the tiles. */
private val CHAT_WIDTH = 320.dp

/** Portrait, typing: the streams' share of the height next to the chat's 1 (they keep their 16:9 inside). */
private const val TYPING_TILES_WEIGHT = 0.6f

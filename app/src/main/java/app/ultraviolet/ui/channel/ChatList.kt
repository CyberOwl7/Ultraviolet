package app.ultraviolet.ui.channel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material3.Surface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalDensity
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.onPinch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ultraviolet.R
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.theme.isDark
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.WhileOpen
import androidx.compose.ui.text.font.FontWeight
import app.ultraviolet.ui.mod.MessageActions
import app.ultraviolet.ui.mod.flagText
import app.ultraviolet.chat.DeletedStyle
import app.ultraviolet.mod.UserFlag

/**
 * What a moderator can do from a chat row (see ui/mod/ChannelModTools.kt). Null for everyone else, who keep the
 * plain chat: long-press for Reply and Copy.
 */
class ChatModHooks(
    /** False for the broadcaster, mods and yourself: Twitch refuses actions against them, so no timeout or ban. */
    val canAct: (ChatMessage) -> Boolean,
    /** The user's own message: they can delete it, also as the broadcaster or a moderator. */
    val isMine: (ChatMessage) -> Boolean,
    val onUser: (ChatMessage) -> Unit,
    /** Shows what can be done about the message (a swipe to the left). */
    val onActions: (ChatMessage) -> Unit,
    /** Asks, then deletes the message. */
    val onDelete: (ChatMessage) -> Unit,
    /** Asks, then times the sender out for so many seconds. */
    val onTimeout: (ChatMessage, seconds: Int) -> Unit,
    /** Asks for how long, then times the sender out. */
    val onCustomTimeout: (ChatMessage) -> Unit,
    /** Asks for a reason, then bans the sender. */
    val onBan: (ChatMessage) -> Unit,
    val onBotWave: (ChatMessage) -> Unit,
    /** Asks for a reason, then warns the sender. */
    val onWarn: (ChatMessage) -> Unit = {},
    /** Asks for how long, then pins the message to the top of chat. */
    val onPin: (ChatMessage) -> Unit = {},
    /** The IDs of the messages AutoMod holds now: their rows have Allow and Deny ([onHeld]). */
    val held: State<Set<String>> = mutableStateOf(emptySet()),
    val onHeld: (messageId: String, allow: Boolean) -> Unit = { _, _ -> },
    /** User ID -> what makes them suspicious (monitored, a possible ban evader, ...): said over their messages. */
    val flags: State<Map<String, UserFlag>> = mutableStateOf(emptyMap()),
)

/**
 * The chat, newest at the bottom. Follows new messages while you're at the bottom; scroll up and it stays where you
 * are, with a button to jump back to the latest.
 *
 * A message swiped right is replied to ([onReply]). Moderators ([mod] set) swipe one left for what they can do about it,
 * find the same on top of the long-press menu, and tap a name for the user card.
 */
@Composable
fun ChatList(
    lines: List<ChatLine>,
    badges: Map<String, String>,
    /** Null where one can't write: a guest, a past video's chat. */
    onReply: ((ChatMessage) -> Unit)?,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.sp,
    mod: ChatModHooks? = null,
    decor: ChatDecor = ChatDecor(),
    /** Shows a "Load earlier messages" row above the oldest line (null: none). */
    earlier: EarlierState? = null,
    onLoadEarlier: () -> Unit = {},
    /**
     * Drawn over the list (floating buttons): gets the empty room below the newest line, in pixels (0 once the
     * lines fill the list), so it can sit where it hides no recent line.
     */
    overlay: (@Composable BoxScope.(roomBelow: () -> Int) -> Unit)? = null,
) {
    // Settings › Chat › Text size, on top of each screen's own size; two fingers on the chat change it.
    val textPinch = rememberTextPinch(decor)
    @Suppress("NAME_SHADOWING")
    val fontSize = fontSize * textPinch.scale(decor.prefs.textScale)
    // The "Load earlier messages" row comes before the first line.
    val header = if (earlier != null && lines.isNotEmpty()) 1 else 0
    // Opens at the newest line, also when coming back to a chat already full (from the mini player, PiP): not at its
    // oldest line, or where it was left, for a moment first. Not saveable: it follows the newest line from there anyway.
    val listState = remember { LazyListState((lines.lastIndex + header).coerceAtLeast(0)) }
    val headerNow by rememberUpdatedState(header)
    val scope = rememberCoroutineScope()
    var follow by remember { mutableStateOf(true) }
    // A message's menu hangs on its row: new messages wait below while it is open, so its buttons stay under the finger.
    var menuOpen by remember { mutableStateOf(false) }

    // The list's own jumps to the newest line aren't the reader scrolling away from it.
    var jumping by remember { mutableStateOf(false) }
    // Each jump runs on its own job: a scroll that interrupts it (the reader's finger, the next jump) cancels the
    // job that scrolled, and that must never be the effect that keeps watching (it stopped for good before, so the
    // keyboard opening hid the newest lines until another message came in).
    val jumpHolder = remember { arrayOfNulls<Job>(1) }
    val latest by rememberUpdatedState(lines)
    /** To the newest line (the last item: after the "Load earlier messages" row, when there is one). */
    fun jumpToNewest() {
        if (latest.isEmpty()) return
        val lastIndex = latest.lastIndex + headerNow
        jumpHolder[0]?.cancel()
        var job: Job? = null
        job = scope.launch {
            try {
                listState.toNewest(lastIndex)
            } catch (_: CancellationException) {
                // interrupted: the next change jumps again
            } finally {
                // Only the latest jump ends "jumping" (a cancelled older one finishing late must not).
                if (jumpHolder[0] === job) jumping = false
            }
        }
        jumpHolder[0] = job
        jumping = true
    }

    LaunchedEffect(listState) {
        snapshotFlow { Triple(listState.isScrollInProgress, listState.canScrollForward, jumping) }.collect { (scrolling, more, auto) ->
            if (scrolling && !auto) follow = !more
        }
    }
    LaunchedEffect(lines.size, follow, menuOpen) {
        if (follow && !menuOpen) jumpToNewest()
    }
    // The list shrinking (the keyboard opening, banners coming) keeps its top line where it was, pushing the newest
    // lines out at the bottom: while following, bring them back into sight.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }.distinctUntilChanged().collect {
            if (follow && !menuOpen) jumpToNewest()
        }
    }
    // And whenever the newest line isn't fully in sight while following (the list settled after the keyboard, a
    // banner, a line growing as its emotes load): checked after each layout, so it can't be missed.
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward && !listState.isScrollInProgress }.distinctUntilChanged().collect { behind ->
            if (behind && follow && !menuOpen && !jumping) jumpToNewest()
        }
    }

    // Older lines put in above while the reader is at the top (by "Load earlier messages"): keep the line they were
    // reading in place, with the newest of the loaded ones just above it, instead of jumping to the oldest loaded.
    val firstKey = lines.firstOrNull()?.key
    val previousFirst = remember { arrayOfNulls<String>(1) }
    LaunchedEffect(firstKey) {
        val before = previousFirst[0]
        previousFirst[0] = firstKey
        if (before == null || headerNow == 0 || follow || listState.firstVisibleItemIndex != 0) return@LaunchedEffect
        val at = latest.indexOfFirst { it.key == before }
        if (at > 0) listState.scrollToItem(at + headerNow - 1)
    }

    Box(if (decor.onTextScale != null) modifier.onPinch(textPinch, textPinch::zoom, textPinch::end) else modifier) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (earlier != null && header == 1) {
                item(key = EARLIER_KEY, contentType = EARLIER_KEY) { EarlierRow(earlier, fontSize, onLoadEarlier) }
            }
            items(lines, key = { it.key }, contentType = { it::class }) { line ->
                when (line) {
                    is ChatLine.Message -> MessageRow(line, badges, fontSize, onReply, mod, decor, onMenu = { menuOpen = it })
                    is ChatEventLine -> EventRow(line, fontSize, decor, mod)
                    is ChatRedemptionLine -> RedemptionRow(line, fontSize, decor)
                    is ChatLine.System -> SystemRow(line, fontSize)
                }
            }
        }
        // Scales only: a fade would clip the button's shadow to a box while it lasts.
        AnimatedVisibility(!follow, Modifier.align(Alignment.BottomCenter).padding(8.dp), enter = scaleIn(Motion.enter()), exit = scaleOut(Motion.exit())) {
            ExtendedFloatingActionButton(
                onClick = { follow = true; jumpToNewest() },
                icon = { Icon(Icons.Default.ArrowDownward, null) },
                text = { Text(stringResource(R.string.chat_paused)) },
            )
        }
        overlay?.let { draw ->
            // Few lines yet: they start at the top and the room below them is empty; read at layout, not here.
            val roomBelow = remember(listState) {
                {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    when {
                        listState.canScrollForward || listState.canScrollBackward -> 0
                        last == null -> info.viewportEndOffset - info.viewportStartOffset
                        else -> (info.viewportEndOffset - (last.offset + last.size)).coerceAtLeast(0)
                    }
                }
            }
            draw(roomBelow)
        }
        // While two fingers change the text size: what it is now.
        Leaving(textPinch.shown, Modifier.align(Alignment.Center)) { scale ->
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                Text(
                    stringResource(R.string.chat_text_size_now, (scale * 100).roundToInt()),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/** The row at the top of chat that loads older messages, or says why it can't. */
@Composable
private fun EarlierRow(state: EarlierState, fontSize: TextUnit, onLoad: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        when (state) {
            EarlierState.Loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            EarlierState.Done -> Text(
                stringResource(R.string.chat_earlier_none),
                fontSize = fontSize,
                lineHeight = fontSize * LINE_HEIGHT,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.outline,
            )
            EarlierState.Idle, EarlierState.Failed -> TextButton(onClick = onLoad) {
                Icon(Icons.Default.History, null, Modifier.size(18.dp))
                Text(
                    stringResource(if (state == EarlierState.Failed) R.string.chat_earlier_retry else R.string.chat_earlier_load),
                    Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

private const val EARLIER_KEY = "earlier"

/** To the newest line, its bottom in sight even when it is taller than the list (a long message, a small list). */
private suspend fun LazyListState.toNewest(lastIndex: Int) {
    scrollToItem(lastIndex)
    if (canScrollForward) scrollBy(TO_END_PX)
}

/** More than any one chat line is tall: [LazyListState.scrollBy] stops at the end. */
private const val TO_END_PX = 100_000f

/** Messages from before the channel was opened are a little dimmer than live ones. */
private const val HISTORICAL_ALPHA = 0.7f

@Composable
private fun MessageRow(
    line: ChatLine.Message,
    badges: Map<String, String>,
    fontSize: TextUnit,
    onReply: ((ChatMessage) -> Unit)?,
    mod: ChatModHooks?,
    decor: ChatDecor,
    /** Its menu opened or closed. */
    onMenu: (Boolean) -> Unit,
) {
    val m = line.message
    val dark = MaterialTheme.colorScheme.isDark
    val nameColor = remember(m.color, m.userId, dark) { readableNameColor(m.color, m.userId, dark) }
    val muted = MaterialTheme.colorScheme.outline

    var revealed by remember(m.id) { mutableStateOf(false) }
    val (text, inline) = chatLineText(
        line, badges, fontSize, dark, nameColor, muted, decor, revealed && line.deleted,
        // Hiding what was deleted is for viewers: a moderator has to see it.
        deletedStyle = if (mod != null && decor.prefs.deleted == DeletedStyle.Hidden) DeletedStyle.Greyed else decor.prefs.deleted,
    )
    // Badges and name come first in the text; a tap up to the end of the name opens the user card.
    val nameEnd = remember(text, m.displayName) {
        text.text.indexOf(m.displayName + if (m.action) " " else ": ").takeIf { it >= 0 }?.let { it + m.displayName.length } ?: 0
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var textTop by remember { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    // Composed from its first opening on (then kept, so it can fade out): most rows never need it.
    var menuUsed by remember { mutableStateOf(false) }
    fun openMenu() {
        menuUsed = true
        menu = true
    }
    val canAct = mod != null && !line.deleted && mod.canAct(m)
    val canDelete = canAct || mod != null && !line.deleted && mod.isMine(m)

    val highlight = ChatHighlight.of(m, line.mentionsMe).background()
    WhileOpen(menu, onMenu)
    SwipeActions(
        onRight = if (onReply != null && !line.deleted) ({ onReply(m) }) else null,
        // Only opens the actions: a swipe is too easily made by accident to delete or time out by itself.
        onLeft = if (mod != null && canDelete) ({ mod.onActions(m) }) else null,
    ) {
        val menuLabel = stringResource(R.string.menu)
        Column(
            Modifier.fillMaxWidth()
                // Read as one item; a long press (screen readers) opens the menu, which has the reply and the user card.
                .semantics(mergeDescendants = true) { onLongClick(menuLabel) { openMenu(); true } }
                .pointerInput(m.id, mod != null, decor.onUser, line.deleted, text) {
                    detectTapGestures(
                        onTap = { pos ->
                            val l = layout ?: return@detectTapGestures
                            val inText = pos - Offset(0f, textTop)
                            val offset = l.getOffsetForPosition(inText)
                            val badge = badgeAt(text, l, inText, BADGE_SLOP.toPx())
                            when {
                                badge != null && decor.onBadge != null -> decor.onBadge.invoke(badge, m.originChannelId)
                                offset <= nameEnd -> (mod?.onUser ?: decor.onUser)?.invoke(m)
                                line.deleted -> revealed = !revealed
                            }
                        },
                        onLongPress = { openMenu() },
                    )
                }
                .highlightCard(highlight)
                .channelStripe(decor, m.channelId)
                .alpha(if (line.historical) HISTORICAL_ALPHA else 1f)
                .padding(vertical = 2.dp),
        ) {
            mod?.flags?.value?.get(m.userId)?.let { ChatLabel(flagText(it), fontSize, MaterialTheme.colorScheme.error, FontWeight.SemiBold) }
            ChatterHeader(m, fontSize)
            if (m.rewardId != null) RedemptionHeader(m, line.count, decor, fontSize)
            else powerUpOf(m.messageType)?.let { PowerUpHeader(it, m, decor, fontSize) }
            m.reply?.let { r ->
                ChatLabel("↪ @${r.parentUserLogin}: ${r.parentText}", fontSize, muted)
            }
            ChatLineBody(text, inline, fontSize, onTextLayout = { layout = it }, modifier = Modifier.onPlaced { textTop = it.positionInParent().y })
            if (!line.deleted) {
                app.ultraviolet.ui.chat.MessageTranslation(m, decor.streamLanguage, fontSize)
                decor.messageExtra?.invoke(m)
            }
        }
        if (menuUsed) MessageMenu(menu, { menu = false }, m, onReply, mod, canAct, canDelete, decor)
    }
}

/**
 * A highlighted message's [color] behind it, rounded and drawn out into the list's side margins, so its text keeps a
 * distance from the edges and still lines up with the other messages. Two in a row stay two: a gap of 2 dp is left.
 */
private fun Modifier.highlightCard(color: Color): Modifier =
    if (color == Color.Transparent) this else drawBehind {
        val out = 6.dp.toPx()
        val gap = 1.dp.toPx()
        drawRoundRect(color, Offset(-out, gap), Size(size.width + 2 * out, size.height - 2 * gap), CornerRadius(6.dp.toPx()))
    }.padding(vertical = 2.dp)

@Composable
private fun MessageMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    m: ChatMessage,
    onReply: ((ChatMessage) -> Unit)?,
    mod: ChatModHooks?,
    canAct: Boolean,
    canDelete: Boolean,
    decor: ChatDecor,
) {
    AppDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (mod != null && canDelete) {
            MessageActions(m, mod, onDismiss, Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
            HorizontalDivider()
        }
        MessageMenuExtras(m, onDismiss, onReply, decor, showUserCard = mod == null)
        if (mod == null) return@AppDropdownMenu
        HorizontalDivider()
        MenuEntry(R.string.mod_user_card, Icons.Default.AccountBox) { onDismiss(); mod.onUser(m) }
        MenuEntry(R.string.mod_pin_ellipsis, Icons.Default.PushPin) { onDismiss(); mod.onPin(m) }
        if (canAct) MenuEntry(R.string.mod_wave_menu, Icons.Default.Groups) { onDismiss(); mod.onBotWave(m) }
    }
}

/**
 * Horizontal swipe on a chat row: far enough ([SWIPE_AT]) it fires when let go, with a haptic tick when it gets there,
 * then the row springs back. A side that does nothing (null) doesn't give way.
 */
@Composable
private fun SwipeActions(onRight: (() -> Unit)?, onLeft: (() -> Unit)?, content: @Composable () -> Unit) {
    if (onRight == null && onLeft == null) {
        Box { content() }
        return
    }
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val haptics = LocalHapticFeedback.current
    // (Narrow windows: never more than this share of the width.)
    // A function: the width read here would compose every new row a second time, once it is measured.
    val swipeAt = with(LocalDensity.current) { SWIPE_AT.toPx() }
    fun limit() = minOf(swipeAt, width * THRESHOLD)
    val state = rememberDraggableState { delta ->
        val limit = limit()
        val before = abs(offset) >= limit
        val room = limit * SWIPE_ROOM
        offset = (offset + delta).coerceIn(if (onLeft != null) -room else 0f, if (onRight != null) room else 0f)
        if (before != abs(offset) >= limit) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    Box(
        Modifier.fillMaxWidth()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .draggable(
                state = state,
                orientation = Orientation.Horizontal,
                onDragStopped = {
                    val limit = limit()
                    when {
                        offset >= limit -> onRight?.invoke()
                        offset <= -limit -> onLeft?.invoke()
                    }
                    animate(offset, 0f) { value, _ -> offset = value }
                },
            ),
    ) {
        // Whether it moved, and whether far enough: only that is read here, so a step of the finger only moves the row.
        val moved by remember { derivedStateOf { offset != 0f } }
        if (moved) SwipeHint(right = { offset > 0 }, armed = { abs(offset) >= limit() }, Modifier.matchParentSize())
        Box(
            Modifier.offset { IntOffset(offset.roundToInt(), 0) }
                .background(if (moved) MaterialTheme.colorScheme.surface else Color.Transparent),
        ) { content() }
    }
}

/** What shows beside a swiped row: what letting go does (reply, or a moderator's actions), in colour once it would. */
@Composable
private fun SwipeHint(right: () -> Boolean, armed: () -> Boolean, modifier: Modifier) {
    val reply = right()
    Box(modifier, contentAlignment = if (reply) Alignment.CenterStart else Alignment.CenterEnd) {
        Icon(
            if (reply) Icons.AutoMirrored.Filled.Reply else Icons.Default.Shield,
            stringResource(if (reply) R.string.chat_reply else R.string.mod_actions),
            Modifier.padding(horizontal = 12.dp).size(20.dp),
            tint = if (armed()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
    }
}

private const val THRESHOLD = 0.35f

/** How far a message is swiped to do something, and how far the row follows the finger at most (times that). */
private val SWIPE_AT = 64.dp
private const val SWIPE_ROOM = 1.25f

/** How far outside a badge's box a tap still counts as on it (fingers; the nearest badge wins). */
private val BADGE_SLOP = 4.dp

/**
 * The badge drawn at [p] (in [l]'s coordinates), by each badge's own box: the badge's line, from the left edge of
 * its placeholder to the right. Not getOffsetForPosition: that gives the nearest caret position, so a tap on a
 * badge's right half read as the space after it, in the name, and opened the user card instead. [slop] widens each
 * box a little; where two overlap, the nearer badge wins.
 */
private fun badgeAt(text: AnnotatedString, l: TextLayoutResult, p: Offset, slop: Float): String? {
    var best: String? = null
    var bestDistance = Float.MAX_VALUE
    for (a in text.getStringAnnotations(BADGE_TAG, 0, text.length)) {
        if (a.start >= l.layoutInput.text.length || a.end > l.layoutInput.text.length) continue
        val line = l.getLineForOffset(a.start)
        if (p.y < l.getLineTop(line) - slop || p.y > l.getLineBottom(line) + slop) continue
        val start = l.getHorizontalPosition(a.start, usePrimaryDirection = true)
        // A line break right after the badge: its box ends where the line does.
        val end = if (l.getLineForOffset(a.end) == line) l.getHorizontalPosition(a.end, usePrimaryDirection = true) else l.getLineRight(line)
        val distance = when {
            p.x < minOf(start, end) -> minOf(start, end) - p.x
            p.x > maxOf(start, end) -> p.x - maxOf(start, end)
            else -> 0f
        }
        if (distance <= slop && distance < bestDistance) {
            best = a.item
            bestDistance = distance
        }
    }
    return best
}

/** A note from the app in chat, with its button (such as "Log in again") when it offers one. */
@Composable
private fun SystemRow(line: ChatLine.System, fontSize: TextUnit) {
    val actions = app.ultraviolet.ui.nav.LocalAppActions.current
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(
            line.text,
            fontSize = fontSize,
            lineHeight = fontSize * LINE_HEIGHT,
            fontStyle = FontStyle.Italic,
            color = if (line.important) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
        when (line.action) {
            app.ultraviolet.playback.NoteAction.Relogin ->
                TextButton(onClick = actions.openRelogin) {
                    Text(stringResource(R.string.relogin_note_action))
                }
            null -> Unit
        }
    }
}

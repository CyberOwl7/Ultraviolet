package app.ultraviolet.ui.channel

import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.ultraviolet.ui.chat.ChatIdentityButton
import app.ultraviolet.ui.chat.ChatIdentitySheet
import app.ultraviolet.ui.chat.ChatIdentityViewModel
import app.ultraviolet.ui.chat.rememberClaimOnPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import app.ultraviolet.R
import app.ultraviolet.emotes.ChatEmotes
import app.ultraviolet.emotes.EmotePickerSheet
import app.ultraviolet.emotes.EmoteSuggestions
import app.ultraviolet.emotes.closedEmote
import app.ultraviolet.emotes.insertEmote
import app.ultraviolet.emotes.offerEmotes
import app.ultraviolet.emotes.rememberListFromStart
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import kotlinx.coroutines.launch

private const val MAX_LENGTH = 500

/** Where the screen and the chat box are laid out, so a touch anywhere but the chat box can drop its focus. */
internal class ChatInputBounds {
    var screen: LayoutCoordinates? = null
    var input: LayoutCoordinates? = null
    /** The message box has focus (state: the channel screen folds stream info and banners away while typing). */
    var focused by mutableStateOf(false)

    fun inInput(p: Offset): Boolean {
        val s = screen?.takeIf { it.isAttached } ?: return false
        val i = input?.takeIf { it.isAttached } ?: return false
        return s.localBoundingBoxOf(i).contains(p)
    }
}

/**
 * On the screen's root: a touch outside the chat box clears its focus, so its cursor stops blinking (and the keyboard
 * closes). The touch still reaches whatever is under it (player, chat, buttons).
 */
internal fun Modifier.clearChatFocusOnTouchOutside(bounds: ChatInputBounds, focus: FocusManager): Modifier =
    onGloballyPositioned { bounds.screen = it }.pointerInput(bounds, focus) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (bounds.focused && !bounds.inInput(down.position)) focus.clearFocus()
        }
    }

/**
 * The message box under the chat, with the emote picker button and emote name suggestions for the word being
 * typed (the user's Twitch emotes and the channel's 7TV/BTTV/FFZ ones).
 */
@Composable
internal fun ChatInput(
    vm: ChannelViewModel,
    replyingTo: String?,
    bounds: ChatInputBounds,
    /** Hidden by holding the badge button: only a handle shows (swipe up on it or the chat, or tap it, to show). */
    hidden: Boolean,
    onHiddenChange: (Boolean) -> Unit,
) {
    // Starts from what was typed here before PiP or minimizing, and keeps that up to date (dropped once the stream
    // is left or another channel plays: NowPlaying.chatDraft).
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(vm.chatDraft) }
    SideEffect { vm.chatDraft = value }
    var sending by remember { mutableStateOf(false) } // not saved: a send ends with the screen
    var picker by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Back while typing closes the keyboard and leaves the box as before it was tapped, instead of leaving the stream
    // (minimizing): composed after ChannelScreen's own back handler, so it goes first while it's on.
    val focusManager = LocalFocusManager.current
    BackHandler(enabled = bounds.focused) { focusManager.clearFocus() }
    val keepKeyboard by vm.keepKeyboardAfterSend.collectAsStateWithLifecycle()
    val identityVm: ChatIdentityViewModel = hiltViewModel()
    val hasWebLogin by identityVm.hasWebLogin.collectAsStateWithLifecycle()
    var identityOpen by rememberSaveable { mutableStateOf(false) }
    val slow by vm.slowMode.collectAsStateWithLifecycle()
    val slowWait = rememberSlowWait(slow)
    val sent by vm.sent.collectAsStateWithLifecycle()
    val send = {
        if (!sending && value.text.isNotBlank() && !(slowWait > 0 && waitsForSlowMode(value.text))) {
            sending = true
            scope.launch {
                val text = value.text
                try {
                    if (vm.send(text)) {
                        val rest = value.withoutSent(text)
                        // Settings › Chat › Keep keyboard open off: sent, so the keyboard closes (kept on a failed send,
                        // with the text still there to try again, and when the next message is being typed already).
                        // Before the box is emptied: losing focus with a word still underlined by the keyboard puts the
                        // box's text back as it was last drawn.
                        if (rest.text.isEmpty() && !keepKeyboard) focusManager.clearFocus()
                        value = rest
                        vm.emotes.recordSent(text) // for the picker's Recently / Most used
                    }
                } finally {
                    sending = false
                }
            }
        }
    }

    // Mentions from the chat (long-press › Mention, user card).
    app.ultraviolet.ui.chat.ChatInsertsEffect(vm.inserts) {
        value = insertText(value, it, MAX_LENGTH)
        onHiddenChange(false) // a mention or reply needs the box
    }
    LaunchedEffect(replyingTo) { if (replyingTo != null && hidden) onHiddenChange(false) }
    // Settings › Emotes: suggestions for any word (not only after ":" and "@"), and avatars on chatter suggestions.
    val plainWords by vm.emotes.prefs.suggestPlainWords.collectAsStateWithLifecycle(true)
    val showAvatars by vm.emotes.prefs.suggestAvatars.collectAsStateWithLifecycle(true)

    // "@name": people seen chatting here (see ChatterList), latest first; a bare "@" lists the latest.
    val mention = if (value.selection.collapsed) mentionQueryAt(value.text, value.selection.start, plainWords) else null
    val mentions = remember(mention) { mention?.let { vm.mentionSuggestions(it) }.orEmpty() }

    /** Puts [word] (an emote's name, "@name") in place of [start] until [end]. */
    fun insert(word: String, start: Int, end: Int) {
        value = value.withWord(word, start, end, MAX_LENGTH)
    }

    if (picker) {
        EmotePickerSheet(
            emotes = vm.emotes,
            onPick = { emote ->
                insert(emote.name, value.selection.min, value.selection.max)
                picker = false
            },
            onDismiss = { picker = false },
        )
    }

    if (hidden) {
        HiddenInputHandle(onShow = { onHiddenChange(false) })
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).onGloballyPositioned { bounds.input = it }.onFocusChanged { bounds.focused = it.hasFocus }) {
        InputExtra(replyingTo) { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.replying_to, name), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.replyTo(null) }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
            }
        }
        EmoteSuggestionRow(value, vm.emotes, plainWords, MAX_LENGTH, onChange = { value = it }, Modifier.fillMaxWidth())
        InputExtra(mention?.takeIf { mentions.isNotEmpty() }?.let { it to mentions }) { (asked, people) ->
            val avatars by vm.chatterAvatars.collectAsStateWithLifecycle()
            // People, not emotes: a frame in their own colour (and their avatar), so the two rows can't be mixed up.
            val frame = MaterialTheme.colorScheme.secondary
            LazyRow(Modifier.fillMaxWidth(), rememberListFromStart(people), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(people, key = { it.login }) { chatter ->
                    if (showAvatars) LaunchedEffect(chatter.login) { vm.wantAvatar(chatter) }
                    SuggestionChip(
                        onClick = { if (asked == mention) insert("@" + chatter.mention, asked.start, asked.end) },
                        label = { Text("@" + chatter.mention, maxLines = 1) },
                        icon = if (showAvatars) ({
                            coil3.compose.AsyncImage(
                                avatars[chatter.userId], null,
                                Modifier.size(20.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                            )
                        }) else null,
                        border = androidx.compose.foundation.BorderStroke(1.5.dp, frame),
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Chat identity (badge, name colour), with a twitch.tv login: the button shows the badge used here.
            // Holding it hides the message box (more room for chat); swiping up on the chat brings it back.
            if (hasWebLogin) {
                ChatIdentityButton(
                    identityVm,
                    onClick = { identityOpen = true },
                    onLongClick = {
                        focusManager.clearFocus()
                        onHiddenChange(true)
                    },
                )
            }
            OutlinedTextField(
                value = value,
                onValueChange = { value = value.typed(it, vm.emotes, MAX_LENGTH) },
                modifier = Modifier.weight(1f).sentMessageKeys(value.text, sent) { value = inBox(it) },
                shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedBorderColor = Color.Transparent,
                ),
                placeholder = {
                    Text(
                        if (slow.applies > 0) stringResource(R.string.send_message_slow, slow.applies) else stringResource(R.string.send_message),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                },
                maxLines = 4,
                // Shift on for each message's first letter, like other messaging apps (the user's choice, though a
                // message that starts with a lowercase emote name needs Shift tapped off first).
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                leadingIcon = {
                    IconButton(onClick = { picker = true }) {
                        Icon(Icons.Outlined.EmojiEmotions, stringResource(R.string.emotes_button))
                    }
                },
                trailingIcon = {
                    SendButton(value.text, sending, slowWait, slow.applies, sent, onSend = { send() }, onPick = { value = inBox(it) })
                },
            )
        }
    }
    if (identityOpen) {
        val channel by vm.state.collectAsStateWithLifecycle()
        ChatIdentitySheet(
            identityVm,
            channelName = channel.user?.displayName ?: channel.login,
            onPage = rememberClaimOnPage(vm),
            onDismiss = { identityOpen = false },
        )
    }
}

/** [this] without [sent], which went out: what was typed on meanwhile stays. */
internal fun TextFieldValue.withoutSent(sent: String): TextFieldValue {
    if (!text.startsWith(sent)) return if (text.isBlank()) TextFieldValue() else this // changed altogether: a new message
    val rest = text.drop(sent.length).trimStart()
    return TextFieldValue(rest, TextRange((selection.end - (text.length - rest.length)).coerceIn(0, rest.length)))
}

/** [this] with [word] in place of [start] until [end] and the cursor after it, at most [max] characters long. */
internal fun TextFieldValue.withWord(word: String, start: Int, end: Int, max: Int): TextFieldValue {
    val (changed, cursor) = insertEmote(text, start, end, word, max)
    return TextFieldValue(changed, TextRange(cursor))
}

/**
 * [new], as the keyboard changed the message box from [this], at most [max] characters long. A ":name:" that was just
 * closed becomes that emote.
 */
internal fun TextFieldValue.typed(new: TextFieldValue, emotes: ChatEmotes?, max: Int): TextFieldValue {
    if (new.text.length > max) return TextFieldValue(new.text.take(max), TextRange(max))
    val catalog = emotes?.catalog?.value ?: return new
    // Asked at every key: the habits only once there is a ":" to close.
    if (!new.selection.collapsed || new.text.getOrNull(new.selection.start - 1) != ':') return new
    val closed = closedEmote(text, new.text, new.selection.start, catalog, emotes.habits()) ?: return new
    return new.withWord(closed.emote.name, closed.start, closed.end, max)
}

/**
 * Emotes to go on with in [value] (see [offerEmotes]): only what can be used in this channel (no other channels' follower
 * or 7TV/BTTV/FFZ emotes). One tapped goes into the text ([onChange]).
 */
@Composable
internal fun EmoteSuggestionRow(value: TextFieldValue, emotes: ChatEmotes, plainWords: Boolean, max: Int, onChange: (TextFieldValue) -> Unit, modifier: Modifier) {
    val catalog by emotes.catalog.collectAsStateWithLifecycle()
    val usage by emotes.usage.collectAsStateWithLifecycle()
    val asked = if (value.selection.collapsed) value.text to value.selection.start else null
    // What chat uses changes all the time: it counts as of the last key, so the row doesn't shuffle under a finger.
    val offers = remember(asked, catalog, usage, plainWords) {
        val here = catalog
        if (asked == null || here == null) emptyList() else offerEmotes(asked.first, asked.second, here, emotes.habits(), plainWords)
    }
    InputExtra(offers.takeIf { it.isNotEmpty() }?.let { asked to it }) { (at, found) ->
        EmoteSuggestions(
            found,
            onPick = {
                if (at == asked) {
                    emotes.recordPick(it.typed, it.emote)
                    onChange(value.withWord(it.emote.name, it.start, it.end, max))
                }
            },
            modifier,
        )
    }
}

/**
 * A row over the message box while there is a [value] for it: it grows and folds, so the chat above glides instead of
 * jumping at every other word typed. While it folds, [content] still gets the last value.
 */
@Composable
internal fun <T : Any> InputExtra(value: T?, content: @Composable (T) -> Unit) = Leaving(
    value,
    enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
    exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.move()),
    content = content,
)

/** What shows of a hidden message box: a handle to tap or swipe up on (as on the chat itself). */
@Composable
private fun HiddenInputHandle(onShow: () -> Unit) {
    val show by androidx.compose.runtime.rememberUpdatedState(onShow)
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { SWIPE_TO_SHOW.toPx() }
    val label = stringResource(R.string.chat_input_show)
    Box(
        Modifier.fillMaxWidth().height(20.dp)
            .clickable(onClickLabel = label, onClick = onShow)
            .pointerInput(Unit) {
                var pulled = 0f
                detectVerticalDragGestures(onDragStart = { pulled = 0f }) { _, dy ->
                    pulled -= dy
                    if (pulled > threshold) {
                        pulled = Float.NEGATIVE_INFINITY // once per drag
                        show()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

/**
 * For the chat list while the message box is hidden: pulling up past its newest line (the drag the list can't use)
 * shows the box again.
 */
@Composable
internal fun rememberSwipeUpToShowInput(enabled: Boolean, onShow: () -> Unit): NestedScrollConnection {
    val on by androidx.compose.runtime.rememberUpdatedState(enabled)
    val show by androidx.compose.runtime.rememberUpdatedState(onShow)
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { SWIPE_TO_SHOW.toPx() }
    return remember(threshold) {
        object : NestedScrollConnection {
            var pulled = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!on || source != NestedScrollSource.UserInput) {
                    pulled = 0f
                } else if (available.y < 0f) {
                    pulled -= available.y
                    if (pulled > threshold) {
                        pulled = 0f
                        show()
                    }
                } else if (consumed.y != 0f) {
                    pulled = 0f
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                pulled = 0f
                return Velocity.Zero
            }
        }
    }
}

private val SWIPE_TO_SHOW = 40.dp

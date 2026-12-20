package app.ultraviolet.ui.channel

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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import app.ultraviolet.R
import app.ultraviolet.emotes.EmotePickerSheet
import app.ultraviolet.emotes.EmoteSuggestions
import app.ultraviolet.emotes.emoteQueryAt
import app.ultraviolet.emotes.insertEmote
import app.ultraviolet.emotes.suggestEmotes
import app.ultraviolet.twitch.emotes.Emote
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
    bounds: ChatInputBounds? = null,
    /** Hidden by holding the badge button: only a handle shows (swipe up on it or the chat, or tap it, to show). */
    hidden: Boolean = false,
    onHiddenChange: (Boolean) -> Unit = {},
) {
    // Starts from what was typed here before PiP or minimizing, and keeps that up to date (dropped once the stream
    // is left or another channel plays: NowPlaying.chatDraft).
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(vm.chatDraft) }
    SideEffect { vm.chatDraft = value }
    var sending by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Back while typing closes the keyboard and leaves the box as before it was tapped, instead of leaving the stream
    // (minimizing): composed after ChannelScreen's own back handler, so it goes first while it's on.
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    BackHandler(enabled = focused) { focusManager.clearFocus() }
    val keepKeyboard by vm.keepKeyboardAfterSend.collectAsStateWithLifecycle()
    val identityVm: ChatIdentityViewModel = hiltViewModel()
    val hasWebLogin by identityVm.hasWebLogin.collectAsStateWithLifecycle()
    var identityOpen by rememberSaveable { mutableStateOf(false) }
    val send = {
        if (!sending && value.text.isNotBlank()) {
            sending = true
            scope.launch {
                val text = value.text
                if (vm.send(text)) {
                    value = TextFieldValue()
                    vm.emotes.recordSent(text) // for the picker's Recently / Most used
                    // Settings › Chat › Keep keyboard open off: sent, so the keyboard closes (kept on a failed send,
                    // with the text still there to try again).
                    if (!keepKeyboard) focusManager.clearFocus()
                }
                sending = false
            }
        }
    }

    // Mentions from the chat (long-press › Mention, user card).
    app.ultraviolet.ui.chat.ChatInsertsEffect(vm.inserts) {
        value = insertText(value, it, MAX_LENGTH)
        onHiddenChange(false) // a mention or reply needs the box
    }
    LaunchedEffect(replyingTo) { if (replyingTo != null && hidden) onHiddenChange(false) }
    // Only what can be used in this channel (no other channels' follower or 7TV/BTTV/FFZ emotes).
    val catalog by vm.emotes.catalog.collectAsStateWithLifecycle()
    val usage by vm.emotes.usage.collectAsStateWithLifecycle()
    val pool = catalog?.usable.orEmpty()
    // Settings › Emotes: suggestions for any word (not only after ":" and "@"), and avatars on chatter suggestions.
    val plainWords by vm.emotes.prefs.suggestPlainWords.collectAsStateWithLifecycle(true)
    val showAvatars by vm.emotes.prefs.suggestAvatars.collectAsStateWithLifecycle(true)
    val query = if (value.selection.collapsed) emoteQueryAt(value.text, value.selection.start, plainWords) else null
    val suggestions = remember(query, pool, usage) { query?.let { suggestEmotes(it.prefix, pool, counts = usage.counts, loose = it.colon) }.orEmpty() }

    // "@name": people seen chatting here (see ChatterList), latest first; a bare "@" lists the latest.
    val mention = if (value.selection.collapsed) mentionQueryAt(value.text, value.selection.start, plainWords) else null
    val mentions = remember(mention) { mention?.let { vm.mentionSuggestions(it.prefix) }.orEmpty() }

    fun insert(emote: Emote, start: Int, end: Int) {
        val (text, cursor) = insertEmote(value.text, start, end, emote.name, MAX_LENGTH)
        value = TextFieldValue(text, TextRange(cursor))
    }

    fun insert(chatter: Chatter, query: MentionQuery) {
        val (text, cursor) = insertEmote(value.text, query.start, query.end, "@" + chatter.mention, MAX_LENGTH)
        value = TextFieldValue(text, TextRange(cursor))
    }

    if (picker) {
        EmotePickerSheet(
            emotes = vm.emotes,
            onPick = { emote ->
                insert(emote, value.selection.min, value.selection.max)
                picker = false
            },
            onDismiss = { picker = false },
        )
    }

    if (hidden) {
        HiddenInputHandle(onShow = { onHiddenChange(false) })
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).onGloballyPositioned { bounds?.input = it }.onFocusChanged { bounds?.focused = it.hasFocus; focused = it.hasFocus }) {
        if (replyingTo != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.replying_to, replyingTo), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.replyTo(null) }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
            }
        }
        if (query != null && suggestions.isNotEmpty()) {
            EmoteSuggestions(suggestions, onPick = { insert(it, query.start, query.end) }, Modifier.fillMaxWidth())
        }
        if (mention != null && mentions.isNotEmpty()) {
            val avatars by vm.chatterAvatars.collectAsStateWithLifecycle()
            // People, not emotes: a frame in their own colour (and their avatar), so the two rows can't be mixed up.
            val frame = MaterialTheme.colorScheme.secondary
            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(mentions, key = { it.login }) { chatter ->
                    if (showAvatars) LaunchedEffect(chatter.login) { vm.wantAvatar(chatter) }
                    SuggestionChip(
                        onClick = { insert(chatter, mention) },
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
                onValueChange = { new ->
                    value = if (new.text.length <= MAX_LENGTH) new else TextFieldValue(new.text.take(MAX_LENGTH), TextRange(MAX_LENGTH))
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedBorderColor = Color.Transparent,
                ),
                placeholder = { Text(stringResource(R.string.send_message)) },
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
                    // Bright when there's something to send; dimmed as before otherwise.
                    IconButton(
                        onClick = { send() },
                        enabled = !sending && value.text.isNotBlank(),
                        colors = IconButtonDefaults.iconButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary,
                            disabledContentColor = LocalContentColor.current.copy(alpha = 0.38f),
                        ),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send))
                    }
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
internal fun rememberSwipeUpToShowInput(enabled: Boolean, onShow: () -> Unit): androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    val on by androidx.compose.runtime.rememberUpdatedState(enabled)
    val show by androidx.compose.runtime.rememberUpdatedState(onShow)
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { SWIPE_TO_SHOW.toPx() }
    return remember(threshold) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            var pulled = 0f

            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (!on || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) {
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
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                pulled = 0f
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
}

private val SWIPE_TO_SHOW = 40.dp

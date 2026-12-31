package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilterChip

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.BackgroundChatPolicy
import app.ultraviolet.chat.BadgeCategory
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.chat.DeletedStyle
import app.ultraviolet.chat.MeStyle
import app.ultraviolet.chat.SharedMarker
import app.ultraviolet.chat.TimestampStyle
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.ui.common.ChipChoices
import app.ultraviolet.ui.common.ChipRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatDisplayViewModel @Inject constructor(
    private val settings: ChatDisplaySettings,
    webLogin: WebLoginStore,
    appSettings: app.ultraviolet.settings.SettingsStore,
) : ViewModel(screenScope()) {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ChatDisplayPrefs())
    /** 7TV is on (Settings › Emotes): its paints and badges can be shown. */
    val sevenTv = appSettings.emoteProviders.map { EmoteProvider.SevenTv in it }.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setStvPaints(on: Boolean) = viewModelScope.launch { settings.setStvPaints(on) }
    val webLogin = webLogin.login

    fun setTimestamps(s: TimestampStyle) = viewModelScope.launch { settings.setTimestamps(s) }
    fun setDeleted(s: DeletedStyle) = viewModelScope.launch { settings.setDeleted(s) }
    fun setShared(s: SharedMarker) = viewModelScope.launch { settings.setSharedMarker(s) }
    fun setMeStyle(s: MeStyle) = viewModelScope.launch { settings.setMeStyle(s) }
    fun setCategory(c: BadgeCategory, shown: Boolean) = viewModelScope.launch { settings.setBadgeCategoryHidden(c, !shown) }
    fun showSet(setId: String) = viewModelScope.launch { settings.setBadgeSetHidden(setId, false) }
    fun setBadgeScale(v: Float) = viewModelScope.launch { settings.setBadgeScale(v) }
    fun setTextScale(v: Float) = viewModelScope.launch { settings.setTextScale(v) }
    fun setStack(on: Boolean) = viewModelScope.launch { settings.setStackRedemptions(on) }
    fun setCards(on: Boolean) = viewModelScope.launch { settings.setEventCards(on) }
    fun setLiveCards(on: Boolean) = viewModelScope.launch { settings.setLiveEventCards(on) }
    fun setChannelEvents(on: Boolean) = viewModelScope.launch { settings.setChannelEvents(on) }
    fun setModEvents(on: Boolean) = viewModelScope.launch { settings.setModEvents(on) }
    fun setPointsEvents(on: Boolean) = viewModelScope.launch { settings.setPointsEvents(on) }
    fun setChatNotices(on: Boolean) = viewModelScope.launch { settings.setChatNotices(on) }
    fun setRedemptionLines(on: Boolean) = viewModelScope.launch { settings.setRedemptionLines(on) }
    fun setJoinNotes(on: Boolean) = viewModelScope.launch { settings.setJoinNotes(on) }
    fun setConnectionNotes(on: Boolean) = viewModelScope.launch { settings.setConnectionNotes(on) }
    fun setRoomNotes(on: Boolean) = viewModelScope.launch { settings.setRoomNotes(on) }
    fun setKeepInStep(on: Boolean) = viewModelScope.launch { settings.setKeepInStep(on) }
    fun setKeepKeyboard(on: Boolean) = viewModelScope.launch { settings.setKeepKeyboardAfterSend(on) }
    fun setBackgroundMinutes(minutes: Int) = viewModelScope.launch { settings.setBackgroundMinutes(minutes) }
    fun setAutoClaim(on: Boolean) = viewModelScope.launch { settings.setAutoClaim(on) }
    fun setClaimOnPage(on: Boolean) = viewModelScope.launch { settings.setClaimOnPage(on) }
    fun setFloatingChatButtons(on: Boolean) = viewModelScope.launch { settings.setFloatingChatButtons(on) }
}

/** Settings › Chat: how messages look (time, deleted ones, badges, Shared Chat), events, channel points. */
internal fun LazyListScope.chatDisplaySettings() {
    item { ChatDisplaySection() }
}

@Composable
private fun ChatDisplaySection(vm: ChatDisplayViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val webLogin by vm.webLogin.collectAsStateWithLifecycle()
    val sevenTv by vm.sevenTv.collectAsStateWithLifecycle()
    val openWebLogin = app.ultraviolet.ui.nav.LocalAppActions.current.openWebLogin
    Column {
        Heading(stringResource(R.string.settings_heading_text))
        Label(stringResource(R.string.settings_chat_text_size_title))
        ScaleChoices(CHAT_TEXT_SCALES, prefs.textScale, vm::setTextScale)
        Label(stringResource(R.string.settings_badge_size_title))
        ScaleChoices(BADGE_SCALES, prefs.badgeScale, vm::setBadgeScale)

        Heading(stringResource(R.string.settings_heading_messages))
        ChoiceMenuRow(
            R.string.settings_timestamps, prefs.timestamps, TimestampStyle.entries,
            label = {
                when (it) {
                    TimestampStyle.None -> stringResource(R.string.timestamps_none)
                    TimestampStyle.Minutes -> stringResource(R.string.timestamps_minutes)
                    TimestampStyle.Seconds -> stringResource(R.string.timestamps_seconds)
                    TimestampStyle.WithDate -> stringResource(R.string.timestamps_date)
                }
            },
            onChoose = vm::setTimestamps,
        )
        ChoiceMenuRow(
            R.string.settings_deleted, prefs.deleted, DeletedStyle.entries,
            label = {
                when (it) {
                    DeletedStyle.Greyed -> stringResource(R.string.deleted_greyed)
                    DeletedStyle.StrikeThrough -> stringResource(R.string.deleted_strike)
                    DeletedStyle.Blurred -> stringResource(R.string.deleted_blurred)
                    DeletedStyle.Hidden -> stringResource(R.string.deleted_hidden)
                }
            },
            onChoose = vm::setDeleted,
            summary = R.string.settings_deleted_summary,
        )
        ChoiceMenuRow(
            R.string.settings_shared_marker, prefs.sharedMarker, SharedMarker.entries,
            label = {
                when (it) {
                    SharedMarker.Avatar -> stringResource(R.string.shared_marker_avatar)
                    SharedMarker.Name -> stringResource(R.string.shared_marker_name)
                    SharedMarker.None -> stringResource(R.string.shared_marker_none)
                }
            },
            onChoose = vm::setShared,
            summary = R.string.settings_shared_marker_summary,
        )
        ChoiceMenuRow(
            R.string.settings_me_style, prefs.meStyle, MeStyle.entries,
            label = {
                when (it) {
                    MeStyle.Italic -> stringResource(R.string.me_style_italic)
                    MeStyle.Colored -> stringResource(R.string.me_style_colored)
                    MeStyle.Both -> stringResource(R.string.me_style_both)
                }
            },
            onChoose = vm::setMeStyle,
            summary = R.string.settings_me_style_summary,
        )
        Label(stringResource(R.string.settings_badges), stringResource(R.string.settings_badges_summary))
        ChipRow(Modifier.padding(horizontal = 16.dp)) {
            BadgeCategory.entries.forEach { c ->
                val shown = c !in prefs.hiddenBadgeCategories
                FilterChip(selected = shown, onClick = { vm.setCategory(c, !shown) }, label = { Text(stringResource(c.label)) })
            }
        }
        if (prefs.hiddenBadgeSets.isNotEmpty()) {
            Hint(stringResource(R.string.settings_hidden_badges))
            RemovableChips(prefs.hiddenBadgeSets.sorted(), { it }, R.string.settings_show_badge_again) { vm.showSet(it) }
        }
        // Shown off while 7TV itself is off, and then does nothing.
        SwitchRow(
            stringResource(R.string.settings_stv_paints),
            stringResource(if (sevenTv) R.string.settings_stv_paints_summary else R.string.settings_stv_paints_needs_7tv),
            prefs.stvPaints && sevenTv,
        ) { on -> if (sevenTv) vm.setStvPaints(on) }
        app.ultraviolet.ui.live.ClipPreviewSetting()
        app.ultraviolet.ui.chat.PronounsSetting()
        app.ultraviolet.ui.chat.TranslateSettings()

        Heading(stringResource(R.string.settings_heading_chat_events))
        SwitchRow(stringResource(R.string.settings_chat_notices), stringResource(R.string.settings_chat_notices_summary), prefs.chatNotices, vm::setChatNotices)
        SwitchRow(stringResource(R.string.settings_event_cards), stringResource(R.string.settings_event_cards_summary), prefs.eventCards, vm::setCards)
        SwitchRow(stringResource(R.string.settings_live_cards), stringResource(R.string.settings_live_cards_summary), prefs.liveEventCards, vm::setLiveCards)
        SwitchRow(stringResource(R.string.settings_channel_events), stringResource(R.string.settings_channel_events_summary), prefs.channelEvents, vm::setChannelEvents)
        SwitchRow(stringResource(R.string.settings_mod_events), stringResource(R.string.settings_mod_events_summary), prefs.modEvents, vm::setModEvents)
        SwitchRow(stringResource(R.string.settings_points_events), stringResource(R.string.settings_points_events_summary), prefs.pointsEvents, vm::setPointsEvents)
        SwitchRow(stringResource(R.string.settings_redemption_lines), stringResource(R.string.settings_redemption_lines_summary), prefs.redemptionLines, vm::setRedemptionLines)
        SwitchRow(stringResource(R.string.settings_stack), stringResource(R.string.settings_stack_summary), prefs.stackRedemptions, vm::setStack)
        SwitchRow(stringResource(R.string.settings_join_notes), stringResource(R.string.settings_join_notes_summary), prefs.joinNotes, vm::setJoinNotes)
        SwitchRow(stringResource(R.string.settings_connection_notes), stringResource(R.string.settings_connection_notes_summary), prefs.connectionNotes, vm::setConnectionNotes)
        SwitchRow(stringResource(R.string.settings_room_notes), stringResource(R.string.settings_room_notes_summary), prefs.roomNotes, vm::setRoomNotes)

        Heading(stringResource(R.string.settings_heading_chat_behavior))
        SwitchRow(stringResource(R.string.settings_keep_keyboard), stringResource(R.string.settings_keep_keyboard_summary), prefs.keepKeyboardAfterSend, vm::setKeepKeyboard)
        SwitchRow(stringResource(R.string.settings_chat_in_step), stringResource(R.string.settings_chat_in_step_summary), prefs.keepInStep, vm::setKeepInStep)
        // How long chat stays connected with the app in the background (BackgroundChat).
        Label(stringResource(R.string.settings_chat_background), stringResource(R.string.settings_chat_background_summary))
        ChipChoices(BackgroundChatPolicy.CHOICES + BackgroundChatPolicy.ALWAYS, prefs.backgroundMinutes, vm::setBackgroundMinutes) { m ->
            if (m == BackgroundChatPolicy.ALWAYS) stringResource(R.string.settings_chat_background_always)
            else stringResource(R.string.settings_chat_background_minutes, m)
        }

        Heading(stringResource(R.string.settings_heading_points))
        // Off: a dialog says where the buttons went (the bar above chat) and what they do there.
        var buttonsMoved by rememberSaveable { mutableStateOf(false) }
        SwitchRow(stringResource(R.string.settings_floating_buttons), stringResource(R.string.settings_floating_buttons_summary), prefs.floatingChatButtons) {
            vm.setFloatingChatButtons(it)
            buttonsMoved = !it
        }
        if (buttonsMoved) {
            app.ultraviolet.ui.chat.ChatButtonsMovedDialog(onUndo = { vm.setFloatingChatButtons(true) }, onDismiss = { buttonsMoved = false })
        }

        SwitchRow(
            stringResource(R.string.settings_auto_claim),
            stringResource(if (webLogin != null) R.string.settings_auto_claim_summary else R.string.settings_auto_claim_needs_login),
            prefs.autoClaim && webLogin != null,
        ) {
            vm.setAutoClaim(it)
            // It needs the twitch.tv login: turning it on without one opens it (and it's on once logged in).
            if (it && webLogin == null) openWebLogin()
        }
        if (prefs.autoClaim && webLogin != null) {
            SwitchRow(
                stringResource(R.string.settings_claim_on_page),
                stringResource(R.string.settings_claim_on_page_summary),
                prefs.claimOnPage,
                vm::setClaimOnPage,
            )
        }
    }
}

/** Sizes in percent; the stored one is picked with some room for rounding. */
@Composable
private fun ScaleChoices(scales: List<Float>, current: Float, onPick: (Float) -> Unit) =
    // A size between the steps (the chat pinched to it) gets a chip of its own while it is the one in use.
    ChipChoices(
        remember(scales, current) { if (scales.any { abs(it - current) < 0.01f }) scales else (scales + current).sorted() },
        scales.firstOrNull { abs(it - current) < 0.01f } ?: current, onPick,
    ) { stringResource(R.string.settings_badge_size, (it * 100).roundToInt()) }

private val BADGE_SCALES = listOf(ChatDisplaySettings.MIN_BADGE_SCALE, 0.85f, 1f, 1.2f, 1.4f, ChatDisplaySettings.MAX_BADGE_SCALE)

private val BadgeCategory.label: Int
    get() = when (this) {
        BadgeCategory.Roles -> R.string.badges_roles
        BadgeCategory.Subscriber -> R.string.badges_subscriber
        BadgeCategory.Bits -> R.string.badges_bits
        BadgeCategory.Predictions -> R.string.badges_predictions
        BadgeCategory.Twitch -> R.string.badges_twitch
        BadgeCategory.Other -> R.string.badges_other
        BadgeCategory.SevenTv -> R.string.badges_seventv
    }

/** Settings › Chat › Text size steps. */
private val CHAT_TEXT_SCALES = listOf(0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.4f, 1.6f, 1.8f)

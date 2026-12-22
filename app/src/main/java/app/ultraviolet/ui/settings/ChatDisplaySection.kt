package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import app.ultraviolet.chat.BackgroundChatPolicy
import app.ultraviolet.chat.BadgeCategory
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.chat.DeletedStyle
import app.ultraviolet.chat.MeStyle
import app.ultraviolet.chat.SharedMarker
import app.ultraviolet.chat.TimestampStyle
import app.ultraviolet.session.WebLoginStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlin.math.abs
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatDisplayViewModel @Inject constructor(
    private val settings: ChatDisplaySettings,
    webLogin: WebLoginStore,
    appSettings: app.ultraviolet.settings.SettingsStore,
) : ViewModel() {
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ChatDisplayPrefs())
    /** 7TV is on (Settings › Emotes): its paints and badges can be shown. */
    val sevenTv = sevenTvOn(appSettings).stateIn(viewModelScope, SharingStarted.Eagerly, true)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatDisplaySection(vm: ChatDisplayViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val webLogin by vm.webLogin.collectAsStateWithLifecycle()
    val openWebLogin = app.ultraviolet.ui.nav.LocalAppActions.current.openWebLogin
    Column {
        Heading(stringResource(R.string.settings_heading_messages))
        Label(stringResource(R.string.settings_timestamps))
        Choices(
            TimestampStyle.entries, prefs.timestamps, vm::setTimestamps,
            label = {
                when (it) {
                    TimestampStyle.None -> stringResource(R.string.timestamps_none)
                    TimestampStyle.Minutes -> stringResource(R.string.timestamps_minutes)
                    TimestampStyle.Seconds -> stringResource(R.string.timestamps_seconds)
                    TimestampStyle.WithDate -> stringResource(R.string.timestamps_date)
                }
            },
        )
        Label(stringResource(R.string.settings_deleted), stringResource(R.string.settings_deleted_summary))
        Choices(
            DeletedStyle.entries, prefs.deleted, vm::setDeleted,
            label = {
                when (it) {
                    DeletedStyle.Greyed -> stringResource(R.string.deleted_greyed)
                    DeletedStyle.StrikeThrough -> stringResource(R.string.deleted_strike)
                    DeletedStyle.Blurred -> stringResource(R.string.deleted_blurred)
                    DeletedStyle.Hidden -> stringResource(R.string.deleted_hidden)
                }
            },
        )
        Label(stringResource(R.string.settings_shared_marker), stringResource(R.string.settings_shared_marker_summary))
        Choices(
            SharedMarker.entries, prefs.sharedMarker, vm::setShared,
            label = {
                when (it) {
                    SharedMarker.Avatar -> stringResource(R.string.shared_marker_avatar)
                    SharedMarker.Name -> stringResource(R.string.shared_marker_name)
                    SharedMarker.None -> stringResource(R.string.shared_marker_none)
                }
            },
        )
        Label(stringResource(R.string.settings_me_style), stringResource(R.string.settings_me_style_summary))
        Choices(
            MeStyle.entries, prefs.meStyle, vm::setMeStyle,
            label = {
                when (it) {
                    MeStyle.Italic -> stringResource(R.string.me_style_italic)
                    MeStyle.Colored -> stringResource(R.string.me_style_colored)
                    MeStyle.Both -> stringResource(R.string.me_style_both)
                }
            },
        )
        SwitchRow(stringResource(R.string.settings_event_cards), stringResource(R.string.settings_event_cards_summary), prefs.eventCards, vm::setCards)
        SwitchRow(stringResource(R.string.settings_stack), stringResource(R.string.settings_stack_summary), prefs.stackRedemptions, vm::setStack)
        SwitchRow(stringResource(R.string.settings_keep_keyboard), stringResource(R.string.settings_keep_keyboard_summary), prefs.keepKeyboardAfterSend, vm::setKeepKeyboard)
        app.ultraviolet.ui.live.ClipPreviewSetting()
        app.ultraviolet.ui.chat.PronounsSetting()

        Label(stringResource(R.string.settings_badges), stringResource(R.string.settings_badges_summary))
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BadgeCategory.entries.forEach { c ->
                val shown = c !in prefs.hiddenBadgeCategories
                FilterChip(selected = shown, onClick = { vm.setCategory(c, !shown) }, label = { Text(stringResource(c.label)) })
            }
        }
        if (prefs.hiddenBadgeSets.isNotEmpty()) {
            Hint(stringResource(R.string.settings_hidden_badges))
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                prefs.hiddenBadgeSets.sorted().forEach { set ->
                    InputChip(
                        selected = false,
                        onClick = { vm.showSet(set) },
                        label = { Text(set) },
                        trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.settings_show_badge_again, set), Modifier.size(16.dp)) },
                    )
                }
            }
        }
        Label(stringResource(R.string.settings_chat_text_size_title))
        ScaleChoices(CHAT_TEXT_SCALES, prefs.textScale, vm::setTextScale)
        Label(stringResource(R.string.settings_badge_size_title))
        ScaleChoices(BADGE_SCALES, prefs.badgeScale, vm::setBadgeScale)
        StvPaintsSwitch(prefs, vm)

        // How long chat stays connected with the app in the background (BackgroundChat).
        Label(stringResource(R.string.settings_chat_background), stringResource(R.string.settings_chat_background_summary))
        ChipChoices(BackgroundChatPolicy.CHOICES + BackgroundChatPolicy.ALWAYS, prefs.backgroundMinutes, vm::setBackgroundMinutes) { m ->
            if (m == BackgroundChatPolicy.ALWAYS) stringResource(R.string.settings_chat_background_always)
            else stringResource(R.string.settings_chat_background_minutes, m)
        }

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
    ChipChoices(scales, scales.firstOrNull { abs(it - current) < 0.01f }, onPick) { stringResource(R.string.settings_badge_size, (it * 100).toInt()) }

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

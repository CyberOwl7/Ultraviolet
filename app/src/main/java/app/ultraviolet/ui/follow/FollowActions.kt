package app.ultraviolet.ui.follow

import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.follows.Follows
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.multi.MultiViewSetup
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.gql.FollowResult
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.settings.rememberLurkSetup
import app.ultraviolet.ui.stream.ConfirmDialog
import app.ultraviolet.websession.WebSessionPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.ultraviolet.ui.common.AppMenuItem

/** A channel as the menus and follow actions need it. */
data class ChannelRef(val id: String, val login: String, val displayName: String, val avatarUrl: String = "") {
    fun toUser() = User(id = id, login = login, displayName = displayName, profileImageUrl = avatarUrl)
}

/** A change to the auto-lurk list and the [message] (string resource) for it. */
data class LurkListed(val on: Boolean, val message: Int)

/** What happened when the user tapped Follow / Unfollow. */
sealed interface FollowProblem {
    val channel: ChannelRef

    /** No twitch.tv web login, which following needs (Helix can't follow). */
    data class NeedsWebLogin(override val channel: ChannelRef) : FollowProblem

    /** Twitch wants an integrity check only its own website and apps can pass. */
    data class NeedsIntegrity(override val channel: ChannelRef, val follow: Boolean) : FollowProblem

    data class WebLoginRejected(override val channel: ChannelRef) : FollowProblem

    data class Failed(override val channel: ChannelRef, val reason: String) : FollowProblem
}

/** Follow, unfollow and save-on-phone for the menus of stream cards and the channel screen. */
@HiltViewModel
class FollowActionsViewModel @Inject constructor(
    private val follows: Follows,
    private val savedChannels: SavedChannels,
    private val multiStreams: MultiStreams,
    session: SessionStore,
    private val avatars: app.ultraviolet.channels.ChannelAvatars,
    homePrefs: app.ultraviolet.ui.home.HomePrefs,
    private val mutedChannels: app.ultraviolet.channels.MutedChannels,
    private val streaks: app.ultraviolet.streaks.WatchStreaks,
    private val autoLurk: app.ultraviolet.streaks.AutoLurk,
) : ViewModel() {
    /** The channels on the auto-lurk list. */
    val lurkIds: StateFlow<Set<String>> = streaks.prefs.map { p -> p.lurkChannels.map { it.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    private val _lurkListed = MutableStateFlow<LurkListed?>(null)
    /** A channel just put on the auto-lurk list or taken off it. */
    val lurkListed: StateFlow<LurkListed?> = _lurkListed.asStateFlow()

    fun setLurkListed(channel: ChannelRef, on: Boolean) {
        viewModelScope.launch {
            streaks.setLurkListed(channel.id, channel.login, on)
            _lurkListed.value = LurkListed(on, autoLurk.listedMessage(on))
        }
    }

    fun lurkListedShown() { _lurkListed.value = null }

    /** Muted channels (MutedChannels): still followed, but in no feed or notification. */
    val mutedIds: StateFlow<Set<String>> = mutedChannels.ids.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun setMuted(channel: ChannelRef, muted: Boolean) {
        viewModelScope.launch { mutedChannels.setMuted(channel.id, channel.login, muted) }
    }

    /** Channel avatars for stream cards, by channel id (see [app.ultraviolet.channels.ChannelAvatars]). */
    val avatarUrls: StateFlow<Map<String, String>> = avatars.urls
    /** Where stream cards show the avatar (Settings › Start screen). */
    val avatarCorner: StateFlow<app.ultraviolet.ui.home.AvatarCorner> = homePrefs.avatarCorner
        .stateIn(viewModelScope, SharingStarted.Eagerly, app.ultraviolet.ui.home.AvatarCorner.BottomStart)

    fun wantAvatar(id: String, login: String) = avatars.want(id, login)

    /** The channels picked for the multi-view. */
    val multi: StateFlow<List<String>> = multiStreams.setup.map { it.logins }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _multiFull = MutableStateFlow(false)
    /** The last "Add to multi-view" found it full. */
    val multiFull: StateFlow<Boolean> = _multiFull.asStateFlow()

    fun addToMulti(login: String) {
        viewModelScope.launch { if (!multiStreams.add(login)) _multiFull.value = true }
    }

    fun multiFullShown() { _multiFull.value = false }

    /** Holding "Watch N together": every picked channel goes (the layout stays); returns them for an undo. */
    suspend fun clearMulti(): MultiViewSetup {
        val before = multiStreams.current()
        multiStreams.clear()
        return before
    }

    fun restoreMulti(setup: MultiViewSetup) {
        viewModelScope.launch { multiStreams.restore(setup) }
    }

    val loggedIn: Boolean = session.account != null
    val savedIds: StateFlow<Set<String>> = savedChannels.channels.map { list -> list.map { it.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Follow changes made in this app session. */
    val changes: StateFlow<Map<String, Boolean>> = follows.changes

    private val _problem = MutableStateFlow<FollowProblem?>(null)
    val problem: StateFlow<FollowProblem?> = _problem.asStateFlow()
    private val _done = MutableStateFlow<Pair<ChannelRef, Boolean>?>(null)
    /** A follow (true) or unfollow (false) that went through. */
    val done: StateFlow<Pair<ChannelRef, Boolean>?> = _done.asStateFlow()

    suspend fun isFollowing(channelId: String): Boolean? = follows.isFollowing(channelId)

    fun setFollowing(channel: ChannelRef, follow: Boolean) {
        viewModelScope.launch {
            _problem.value = when (val r = if (follow) follows.follow(channel.id) else follows.unfollow(channel.id)) {
                FollowResult.Success -> {
                    _done.value = channel to follow
                    null
                }
                FollowResult.NoWebLogin -> FollowProblem.NeedsWebLogin(channel)
                FollowResult.NeedsIntegrity -> FollowProblem.NeedsIntegrity(channel, follow)
                FollowResult.WebLoginRejected -> FollowProblem.WebLoginRejected(channel)
                is FollowResult.Failed -> FollowProblem.Failed(channel, r.reason)
            }
        }
    }

    fun setSaved(channel: ChannelRef, saved: Boolean) {
        viewModelScope.launch { if (saved) savedChannels.save(channel.toUser()) else savedChannels.remove(channel.id) }
    }

    fun problemShown() { _problem.value = null }
    fun doneShown() { _done.value = null }
}

/**
 * Menu entries for a channel: its twitch.tv page (mobile / desktop), Follow or Unfollow and auto-lurk (with an account) and
 * saving it on the phone. [following] null = not known yet. Unfollowing asks first (via [onUnfollowRequest]).
 */
@Composable
fun ChannelMenuItems(
    channel: ChannelRef,
    following: Boolean?,
    saved: Boolean,
    loggedIn: Boolean,
    /** Null: no multi-view entry. True: already in it. */
    inMulti: Boolean?,
    onAddToMulti: () -> Unit,
    onDismiss: () -> Unit,
    onFollow: () -> Unit,
    onUnfollowRequest: () -> Unit,
    onSaved: (Boolean) -> Unit,
    /** Null: no Mute entry. True: muted now. */
    muted: Boolean? = null,
    onMuted: (Boolean) -> Unit = {},
    /** On the auto-lurk list (offered with an account only, as lurking needs one). */
    lurked: Boolean = false,
    onLurked: (Boolean) -> Unit = {},
) {
    val actions = LocalAppActions.current
    if (inMulti != null) {
        AppMenuItem(
            text = { Text(stringResource(R.string.multi_add_to)) },
            leadingIcon = { Icon(Icons.Default.GridView, null) },
            enabled = !inMulti,
            onClick = { onDismiss(); onAddToMulti() },
        )
    }
    AppMenuItem(
        text = { Text(stringResource(R.string.profile_open)) },
        leadingIcon = { Icon(Icons.Default.AccountBox, null) },
        onClick = { onDismiss(); actions.openProfile(channel.login) },
    )
    if (loggedIn) {
        AppMenuItem(
            text = {
                Text(
                    stringResource(
                        when (following) {
                            true -> R.string.nav_unfollow
                            false -> R.string.nav_follow
                            null -> R.string.nav_follow_checking
                        },
                    ),
                )
            },
            leadingIcon = { Icon(if (following == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null) },
            enabled = following != null,
            onClick = {
                onDismiss()
                if (following == true) onUnfollowRequest() else onFollow()
            },
        )
    }
    if (loggedIn) {
        AppMenuItem(
            text = { Text(stringResource(if (lurked) R.string.lurk_list_turn_off else R.string.lurk_list_turn_on)) },
            leadingIcon = { Icon(if (lurked) Icons.Default.HeadsetOff else Icons.Default.Headphones, null) },
            onClick = { onDismiss(); onLurked(!lurked) },
        )
    }
    AppMenuItem(
        text = { Text(stringResource(if (saved) R.string.channel_unsave else R.string.channel_save)) },
        leadingIcon = { Icon(if (saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, null) },
        onClick = { onDismiss(); onSaved(!saved) },
    )
    if (muted != null) {
        AppMenuItem(
            text = { Text(stringResource(if (muted) R.string.channel_unmute else R.string.channel_mute)) },
            leadingIcon = { Icon(if (muted) Icons.Default.Visibility else Icons.Default.VisibilityOff, null) },
            onClick = { onDismiss(); onMuted(!muted) },
        )
    }
}

/** The unfollow confirmation, and what to do when following didn't work. Place once per screen. */
@Composable
fun FollowDialogs(vm: FollowActionsViewModel, confirmUnfollow: ChannelRef?, onConfirmDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val actions = LocalAppActions.current
    val problem by vm.problem.collectAsStateWithLifecycle()
    val done by vm.done.collectAsStateWithLifecycle()
    val multiFull by vm.multiFull.collectAsStateWithLifecycle()
    LaunchedEffect(multiFull) {
        if (multiFull) {
            Toast.makeText(context, resources.getString(R.string.multi_full), Toast.LENGTH_SHORT).show()
            vm.multiFullShown()
        }
    }
    val lurkListed by vm.lurkListed.collectAsStateWithLifecycle()
    val lurkSetup = rememberLurkSetup()
    LaunchedEffect(lurkListed) {
        lurkListed?.let {
            Toast.makeText(context, resources.getString(it.message), Toast.LENGTH_LONG).show()
            if (it.on) lurkSetup.added()
            vm.lurkListedShown()
        }
    }
    LaunchedEffect(done) {
        done?.let { (channel, follow) ->
            Toast.makeText(
                context,
                resources.getString(if (follow) R.string.nav_followed else R.string.nav_unfollowed, channel.displayName),
                Toast.LENGTH_SHORT,
            ).show()
            vm.doneShown()
        }
    }
    if (confirmUnfollow != null) {
        ConfirmDialog(
            title = stringResource(R.string.nav_unfollow_title, confirmUnfollow.displayName),
            text = stringResource(R.string.nav_unfollow_text),
            confirmLabel = stringResource(R.string.nav_unfollow),
            onConfirm = { vm.setFollowing(confirmUnfollow, false) },
            onDismiss = onConfirmDismiss,
        )
    }
    val p = problem ?: return
    val openOnTwitch = {
        vm.problemShown()
        if (!Browser.open(context, twitchChannelUrl(p.channel.login, mobile = true))) {
            Toast.makeText(context, R.string.no_browser_for_page, Toast.LENGTH_LONG).show()
        }
    }
    AlertDialog(
        onDismissRequest = vm::problemShown,
        icon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
        title = { Text(stringResource(R.string.nav_follow_problem_title)) },
        text = {
            Text(
                when (p) {
                    is FollowProblem.NeedsWebLogin -> stringResource(R.string.nav_follow_needs_web_login)
                    is FollowProblem.NeedsIntegrity ->
                        stringResource(if (p.follow) R.string.websession_follow_needs_integrity else R.string.websession_unfollow_needs_integrity)
                    is FollowProblem.WebLoginRejected -> stringResource(R.string.nav_follow_web_login_rejected)
                    is FollowProblem.Failed -> stringResource(R.string.nav_follow_failed, p.reason)
                },
            )
        },
        confirmButton = {
            if (p is FollowProblem.NeedsIntegrity) {
                // Twitch's own Follow button, on its page signed in for this page only (see SignedInPage).
                TextButton(onClick = {
                    vm.problemShown()
                    actions.openSignedInPage(p.channel.login, p.channel.id, if (p.follow) WebSessionPurpose.Follow else WebSessionPurpose.Unfollow)
                }) { Text(stringResource(if (p.follow) R.string.websession_follow_on_page else R.string.websession_unfollow_on_page)) }
            } else {
                TextButton(onClick = openOnTwitch) { Text(stringResource(R.string.nav_open_on_twitch)) }
            }
        },
        dismissButton = {
            when {
                p is FollowProblem.NeedsWebLogin || p is FollowProblem.WebLoginRejected ->
                    TextButton(onClick = { vm.problemShown(); actions.openWebLogin() }) { Text(stringResource(R.string.web_login_button)) }
                p is FollowProblem.NeedsIntegrity -> Row {
                    TextButton(onClick = openOnTwitch) { Text(stringResource(R.string.websession_open_in_browser)) }
                    if (p.follow) {
                        TextButton(onClick = { vm.problemShown(); vm.setSaved(p.channel, true) }) { Text(stringResource(R.string.nav_save_instead)) }
                    }
                }
                else -> TextButton(onClick = vm::problemShown) { Text(stringResource(R.string.nav_close)) }
            }
        },
    )
}

/** Remembers which channel's unfollow is waiting for confirmation. */
class UnfollowConfirmation {
    var channel by mutableStateOf<ChannelRef?>(null)
}

@Composable
fun rememberUnfollowConfirmation() = remember { UnfollowConfirmation() }

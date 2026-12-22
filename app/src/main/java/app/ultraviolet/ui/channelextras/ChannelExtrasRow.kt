package app.ultraviolet.ui.channelextras

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.follows.Follows
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.session.SessionStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.follow.ChannelRef
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.follow.FollowDialogs
import app.ultraviolet.ui.follow.rememberUnfollowConfirmation
import app.ultraviolet.ui.home.TagChip
import app.ultraviolet.ui.nav.LocalAppActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem

/** Follow state and the per-channel go-live notification switch for the channel screen. */
@HiltViewModel
class ChannelExtrasViewModel @Inject constructor(
    private val follows: Follows,
    private val notificationPrefs: NotificationPrefs,
    settings: SettingsStore,
    session: SessionStore,
    private val mutedChannels: app.ultraviolet.channels.MutedChannels,
) : ViewModel() {
    val loggedIn = session.account != null
    /** Muted with "Mute" (no feeds, no notifications; still followed). */
    val hidden: StateFlow<Set<String>> = mutedChannels.ids.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun setHidden(user: User, hidden: Boolean) {
        viewModelScope.launch { mutedChannels.setMuted(user.id, user.login, hidden) }
    }
    val notificationsOn: StateFlow<Boolean> = settings.goLiveNotifications.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val muted: StateFlow<Set<String>> = notificationPrefs.prefs.map { it.muted.keys }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    private val _following = MutableStateFlow<Boolean?>(null)
    /** Null until known (or without an account). */
    val following: StateFlow<Boolean?> = _following.asStateFlow()
    private var boundId: String? = null

    /** This channel was followed (true) or unfollowed (false) in the app, from this screen or a menu. */
    val followChanged: Flow<Boolean> = follows.changes.map { c -> boundId?.let { c[it] } }.distinctUntilChanged().drop(1).filterNotNull()

    init {
        // A follow or unfollow from a menu or this screen's button.
        viewModelScope.launch { follows.changes.collect { c -> boundId?.let { id -> c[id]?.let { _following.value = it } } } }
    }

    fun bind(channelId: String) {
        if (boundId == channelId || !loggedIn) return
        boundId = channelId
        viewModelScope.launch { _following.value = follows.isFollowing(channelId) }
    }

    fun setMuted(user: User, muted: Boolean) {
        viewModelScope.launch { notificationPrefs.setMuted(user.id, user.login, muted) }
    }

    /** Favorite channels for go-live notifications (Settings › Notifications › Advanced). */
    val favorites: StateFlow<Set<String>> = notificationPrefs.prefs.map { it.favorites.keys }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun setFavorite(user: User, favorite: Boolean) {
        viewModelScope.launch { notificationPrefs.setFavorite(user.id, user.login, favorite) }
    }
}

/**
 * Under the stream title on the channel screen: the channel's name, the stream's tags, the go-live bell for this channel (when go-live
 * notifications are on), Follow / Following (with an account) and the channel's menu ([ChannelMenuButton]). On the
 * channel's own page, where the title bar has that menu, it is left out when there would be nothing in it.
 */
@Composable
fun ChannelExtrasRow(
    user: User?,
    stream: Stream?,
    /** Called after a follow (true) or unfollow (false) of this channel went through (e.g. to reload emotes). */
    onFollowChanged: (Boolean) -> Unit = {},
    /** The menu, and the channel's name: off on the channel's page itself, which has both on top. */
    showProfile: Boolean = true,
    /** Drawn over the video (landscape info overlay): no background of its own, white icons. */
    overVideo: Boolean = false,
    vm: ChannelExtrasViewModel = hiltViewModel(),
    follow: FollowActionsViewModel = hiltViewModel(),
) {
    user ?: return
    LaunchedEffect(user.id) { vm.bind(user.id) }
    val followChanged by rememberUpdatedState(onFollowChanged)
    LaunchedEffect(vm) { vm.followChanged.collect { followChanged(it) } }
    val following by vm.following.collectAsStateWithLifecycle()
    val notificationsOn by vm.notificationsOn.collectAsStateWithLifecycle()
    val muted by vm.muted.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val unfollow = rememberUnfollowConfirmation()
    val channel = ChannelRef(user.id, user.login, user.displayName, user.profileImageUrl)
    val tags = stream?.tags.orEmpty()
    if (!showProfile && tags.isEmpty() && !notificationsOn && !vm.loggedIn) return

    // A band of its own under the stream's title; on the channel's page and over the video, just the buttons.
    val rowModifier = when {
        overVideo -> Modifier.fillMaxWidth().height(40.dp)
        showProfile -> Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp).height(44.dp)
        else -> Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).height(44.dp)
    }
    val offTint = if (overVideo) Color.White.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
    CompositionLocalProvider(LocalContentColor provides if (overVideo) Color.White else LocalContentColor.current) {
    Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
        LazyRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = PaddingValues(end = 8.dp),
        ) {
            // Whose stream it is, before its tags: the line above has the title. Offline, that line is the name already.
            if (stream != null && showProfile && !overVideo) {
                item(key = "name") {
                    Text(
                        user.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 160.dp).clip(CircleShape).clickable { actions.openProfile(user.login) }.padding(end = 6.dp, top = 4.dp, bottom = 4.dp),
                    )
                }
            }
            // A tag: live streams with it (the start screen's Browse page).
            items(tags) { tag -> TagChip(tag, onClick = { actions.openTagSearch(tag) }) }
        }
        if (notificationsOn) {
            val isMuted = user.id in muted
            IconButton(onClick = { vm.setMuted(user, !isMuted) }) {
                Icon(
                    when {
                        isMuted -> Icons.Default.NotificationsOff
                        user.id in favorites -> Icons.Default.NotificationsActive // a notification favorite
                        else -> Icons.Default.Notifications
                    },
                    stringResource(if (isMuted) R.string.nav_notify_channel_off else R.string.nav_notify_channel_on),
                    tint = if (isMuted) offTint else MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (vm.loggedIn) {
            val small = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            when (following) {
                true -> OutlinedButton(onClick = { unfollow.channel = channel }, contentPadding = small, modifier = Modifier.height(34.dp)) {
                    Icon(Icons.Default.Favorite, null, Modifier.size(16.dp))
                    Text(stringResource(R.string.nav_following_button), Modifier.padding(start = 4.dp))
                }
                false -> FilledTonalButton(onClick = { follow.setFollowing(channel, true) }, contentPadding = small, modifier = Modifier.height(34.dp)) {
                    Icon(Icons.Default.FavoriteBorder, null, Modifier.size(16.dp))
                    Text(stringResource(R.string.nav_follow), Modifier.padding(start = 4.dp))
                }
                null -> Unit
            }
        }
        if (showProfile) ChannelMenuButton(user, showProfile = true, vm)
    }
    }
    FollowDialogs(follow, unfollow.channel, onConfirmDismiss = { unfollow.channel = null })
}

/** The channel's ⋮ menu: its page and the chat search ([showProfile]: not on that page itself), mute, favorite, twitch.tv page. */
@Composable
fun ChannelMenuButton(user: User, showProfile: Boolean, vm: ChannelExtrasViewModel = hiltViewModel()) {
    val notificationsOn by vm.notificationsOn.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val hidden by vm.hidden.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val context = LocalContext.current
    val resources = LocalResources.current
    var menu by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.nav_channel_menu, user.displayName)) }
        AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }, fromEdge = 8.dp) {
            if (showProfile) {
                AppMenuItem(
                    text = { Text(stringResource(R.string.profile_open)) },
                    leadingIcon = { Icon(Icons.Default.AccountBox, null) },
                    onClick = { menu = false; actions.openProfile(user.login) },
                )
            }
            // The chat kept on the phone (ui/chat/ChatSearchSheet.kt); on the channel screen only.
            if (showProfile) {
                AppMenuItem(
                    text = { Text(stringResource(R.string.chat_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    onClick = { menu = false; search = true },
                )
            }
            app.ultraviolet.presence.PresenceMenuItem(user.login, onDone = { menu = false }) // only for picked channels
            if (notificationsOn) {
                val isFavorite = user.id in favorites
                AppMenuItem(
                    text = { Text(stringResource(if (isFavorite) R.string.notify_favorite_remove_menu else R.string.notify_favorite_add_menu)) },
                    leadingIcon = { Icon(if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder, null) },
                    onClick = {
                        menu = false
                        vm.setFavorite(user, !isFavorite)
                        Toast.makeText(context, resources.getString(if (isFavorite) R.string.notify_favorite_removed else R.string.notify_favorite_added, user.displayName), Toast.LENGTH_SHORT).show()
                    },
                )
            }
            val isHidden = user.id in hidden
            AppMenuItem(
                text = { Text(stringResource(if (isHidden) R.string.channel_unmute else R.string.channel_mute)) },
                leadingIcon = { Icon(if (isHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff, null) },
                onClick = {
                    menu = false
                    vm.setHidden(user, !isHidden)
                    Toast.makeText(context, resources.getString(if (isHidden) R.string.channel_unmuted else R.string.channel_muted, user.displayName), Toast.LENGTH_SHORT).show()
                },
            )
            AppMenuItem(
                text = { Text(stringResource(R.string.nav_open_in_browser)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                onClick = {
                    menu = false
                    if (!Browser.open(context, twitchChannelUrl(user.login, mobile = true))) {
                        Toast.makeText(context, R.string.no_browser_for_page, Toast.LENGTH_LONG).show()
                    }
                },
            )
        }
    }
    if (search) app.ultraviolet.ui.chat.ChatSearchSheet(user.id, onDismiss = { search = false })
}

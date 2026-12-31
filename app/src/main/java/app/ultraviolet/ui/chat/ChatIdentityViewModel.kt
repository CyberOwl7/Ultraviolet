package app.ultraviolet.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppTexts
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.updateUserChatColor
import app.ultraviolet.twitch.publicapi.ChatIdentity
import app.ultraviolet.twitch.publicapi.IdentityBadge
import app.ultraviolet.twitch.publicapi.IdentityResult
import app.ultraviolet.twitch.publicapi.NamedChatColor
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.ChannelRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Chat Identity sheet: what it shows, what is being changed, and how the last change went. */
data class IdentityUi(
    val identity: ChatIdentity? = null,
    val loading: Boolean = false,
    /** The identity couldn't be read, and there is none from before. */
    val loadFailed: Boolean = false,
    /** What is being changed now ("global", "channel", "color"), or null. */
    val busy: String? = null,
    val last: IdentityChange? = null,
)

/** How the last change went. */
sealed interface IdentityChange {
    data object Done : IdentityChange
    /** Twitch kept the old colour: a custom one needs Turbo or Prime. */
    data object ColorNotTaken : IdentityChange
    data object IntegrityRequired : IdentityChange
    data class Failed(val reason: String) : IdentityChange
}

/**
 * The viewer's chat identity in this channel (Chat Identity button left of the chat input): name colour, global badge
 * and the badge used in this channel instead of it, read and changed with the twitch.tv login ([ViewerGql]). The name
 * colour falls back to Twitch's API ([HelixClient.updateUserChatColor]) when the website refuses and the login has
 * its scope.
 */
@HiltViewModel
class ChatIdentityViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val gql: ViewerGql,
    private val helix: HelixClient,
    private val session: SessionStore,
    webLogin: WebLoginStore,
) : ViewModel(screenScope()) {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val _ui = MutableStateFlow(IdentityUi())
    val ui: StateFlow<IdentityUi> = _ui.asStateFlow()

    /** Whether there is a twitch.tv login to read and change the identity with. */
    val hasWebLogin: StateFlow<Boolean> = webLogin.login.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, webLogin.login.value != null)

    /** Reads the identity (for the button's badge, and again when the sheet opens). */
    fun load() {
        if (!gql.hasLogin || _ui.value.loading) return
        _ui.update { it.copy(loading = true) }
        viewModelScope.launch {
            catching { gql.chatIdentity(login) }
                .onSuccess { id -> _ui.update { it.copy(identity = id ?: it.identity, loading = false, loadFailed = id == null && it.identity == null) } }
                .onFailure { e ->
                    DebugLog.warn("identity", "Chat identity not available: ${e.javaClass.simpleName}")
                    _ui.update { it.copy(loading = false, loadFailed = it.identity == null) }
                }
        }
    }

    /** Clears the last change's line (the sheet opening again). */
    fun clearLast() = _ui.update { it.copy(last = null) }

    fun selectGlobal(badge: IdentityBadge?) = change("global") {
        val result = gql.selectGlobalBadge(badge)
        if (result == IdentityResult.Done) _ui.update { it.copy(identity = it.identity?.copy(selectedGlobal = badge)) }
        result.toChange()
    }

    /** Uses [badge] in this channel instead of the global badge; null goes back to the global one. */
    fun selectChannel(badge: IdentityBadge?) = change("channel") {
        val channelId = _ui.value.identity?.channelId ?: return@change IdentityChange.Failed(AppTexts.get(R.string.reason_channel_not_named))
        val result = gql.selectChannelBadge(channelId, badge)
        if (result == IdentityResult.Done) _ui.update { it.copy(identity = it.identity?.copy(selectedChannel = badge)) }
        result.toChange()
    }

    /**
     * Sets the name colour: a [named] one (Twitch's own client sends its name; if Twitch doesn't take that, its hex),
     * or a custom [hex] ("#RRGGBB", Turbo and Prime only). Done once Twitch reads the colour back.
     */
    fun setColor(named: NamedChatColor?, hex: String) = change("color") {
        val want = hex.uppercase()
        val tries = listOfNotNull(named?.gqlName, want).distinct()
        var last: IdentityChange = IdentityChange.ColorNotTaken
        for (color in tries) {
            val (result, now) = gql.updateChatColor(color)
            if (result != IdentityResult.Done) {
                last = result.toChange()
                // Refused for the integrity check: the hex would be too. Another refusal: the hex may still go.
                if (result == IdentityResult.IntegrityRequired) break else continue
            }
            // Twitch answers with the colour it has; read it again once if that isn't the new one yet.
            val read = now?.takeIf { it == want } ?: run {
                delay(READ_BACK_MS)
                catching { gql.chatColor() }.getOrNull()
            }
            if (read == want) {
                last = IdentityChange.Done
                break
            }
            last = IdentityChange.ColorNotTaken
        }
        if (last == IdentityChange.IntegrityRequired && session.hasScopes(Scopes.chatColor)) {
            // The website wants its integrity check: Twitch's API does the same without it.
            val me = session.account?.userId
            if (me != null) {
                last = catching { helix.updateUserChatColor(me, named?.helixName ?: want) }
                    .fold({ IdentityChange.Done }, { IdentityChange.Failed(it.message.orEmpty().take(160)) })
            }
        }
        if (last == IdentityChange.Done) _ui.update { it.copy(identity = it.identity?.copy(chatColor = want)) }
        last
    }

    /** One change at a time, its outcome in [IdentityUi.last]; the identity is read again after it. */
    private fun change(what: String, block: suspend () -> IdentityChange) {
        if (_ui.value.busy != null) return
        _ui.update { it.copy(busy = what, last = null) }
        viewModelScope.launch {
            val outcome = catching { block() }.getOrElse { IdentityChange.Failed(it.javaClass.simpleName) }
            when (outcome) {
                IdentityChange.Done -> DebugLog.log("identity", "Chat identity changed ($what)")
                else -> DebugLog.warn("identity", "Chat identity not changed ($what): $outcome")
            }
            _ui.update { it.copy(busy = null, last = outcome) }
            if (outcome == IdentityChange.Done) {
                delay(REREAD_MS)
                load()
            }
        }
    }

    private fun IdentityResult.toChange(): IdentityChange = when (this) {
        IdentityResult.Done -> IdentityChange.Done
        IdentityResult.IntegrityRequired -> IdentityChange.IntegrityRequired
        is IdentityResult.Failed -> IdentityChange.Failed(reason)
    }

    private companion object {
        const val READ_BACK_MS = 600L
        const val REREAD_MS = 1_500L
    }
}

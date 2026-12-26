package app.ultraviolet.ui.events

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.events.ChannelEvents
import app.ultraviolet.events.EventPrefs
import app.ultraviolet.events.EventsNow
import app.ultraviolet.events.LiveBar
import app.ultraviolet.extensions.ExtensionActions
import app.ultraviolet.extensions.ExtensionSession
import app.ultraviolet.follows.Follows
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.events.CharityDrive
import app.ultraviolet.twitch.events.CreatorGoal
import app.ultraviolet.twitch.events.EventLook
import app.ultraviolet.twitch.events.GiftEvent
import app.ultraviolet.twitch.events.Leaderboard
import app.ultraviolet.twitch.events.Sponsor
import app.ultraviolet.twitch.extensions.BitsOffer
import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.twitch.extensions.ExtensionProduct
import app.ultraviolet.twitch.extensions.ExtensionsGql
import app.ultraviolet.twitch.gql.FollowResult
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.publicapi.BitsResult
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.chat.DismissedBanners
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** One page of the strip over the chat. [key]: what closing it is remembered by ([DismissedBanners]). */
sealed interface EventItem {
    val key: String

    data class Gifts(val gifts: GiftEvent, val look: EventLook?) : EventItem {
        override val key get() = "event:gifts:" + gifts.id
    }
    data class Bar(val bar: LiveBar) : EventItem {
        override val key get() = "event:bar:" + bar.bar.id
    }
    data class Sponsored(val sponsor: Sponsor) : EventItem {
        override val key get() = "event:sponsor:${sponsor.kind}:" + sponsor.id
    }
    data class Charity(val drive: CharityDrive) : EventItem {
        override val key get() = "event:charity:" + drive.id
    }
    data class Goal(val goal: CreatorGoal) : EventItem {
        override val key get() = "event:goal:" + goal.id
    }
    data class Board(val board: Leaderboard, val channelId: String) : EventItem {
        override val key get() = "event:board:$channelId:" + board.kind
    }
    data class Extensions(val list: List<ChannelExtension>, val channelId: String) : EventItem {
        override val key get() = "event:extensions:$channelId"
    }
}

/** The channel's events for the screen. [items]: all there are; [strip]: those over the chat (not closed by the viewer). */
data class EventsUi(
    val channelId: String = "",
    val login: String = "",
    val channel: String = "",
    val items: List<EventItem> = emptyList(),
    val strip: List<EventItem> = emptyList(),
) {
    val extensions: List<ChannelExtension> get() = items.firstNotNullOfOrNull { it as? EventItem.Extensions }?.list.orEmpty()
}

/** The bars over the chat for what [ChannelEvents] knows of the channel being watched, its extensions, and what is open of them. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EventsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val directory: ChannelDirectory,
    private val events: ChannelEvents,
    private val extensionsGql: ExtensionsGql,
    private val hermes: HermesClient,
    private val viewer: ViewerGql,
    private val follows: Follows,
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val dismissed: DismissedBanners,
) : ViewModel() {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val category = MutableStateFlow<String?>(null)

    /** Read while the screen is up (and a little longer, so a turned phone doesn't read it all again). */
    val ui: StateFlow<EventsUi> = flow {
        val user = directory.userOnceReachable(login) ?: return@flow
        val extensions = events.shown.map { EventPrefs.Kind.Extensions in it }.distinctUntilChanged().flatMapLatest { on -> if (on) installed(user.id) else flowOf(emptyList()) }
        emitAll(
            combine(events.follow(user.id, category), extensions, dismissed.version) { now, list, _ ->
                val items = items(now, list, user.id, System.currentTimeMillis())
                EventsUi(user.id, user.login, user.displayName, items, items.filter { it.key !in dismissed })
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEEP_MS), EventsUi())

    fun category(id: String?) {
        category.value = id?.ifBlank { null }
    }

    fun dismiss(item: EventItem) = dismissed.add(item.key)

    // ---- What is open --------------------------------------------------------------------------------------------

    /** The "What's on" window, at [item] when it was opened from one. */
    data class Sheet(val item: String?)

    private val _sheet = MutableStateFlow<Sheet?>(null)
    val sheet: StateFlow<Sheet?> = _sheet.asStateFlow()

    fun openSheet(item: EventItem? = null) {
        _sheet.value = Sheet(item?.key)
    }

    fun closeSheet() {
        _sheet.value = null
    }

    private val _open = MutableStateFlow<ExtensionSession?>(null)
    /** The extension that is open. */
    val open: StateFlow<ExtensionSession?> = _open.asStateFlow()
    private var openScope: CoroutineScope? = null

    /** Opens [extension]; [language] is the app's ("de"), [locale] the phone's ("de-DE"). */
    fun openExtension(extension: ChannelExtension, language: String, locale: String, dark: Boolean) {
        closeExtension()
        closeSheet()
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
        openScope = scope
        val channelId = ui.value.channelId
        scope.launch {
            // Whose Bits are spent and who is told the extension is the twitch.tv login's account, not always the app's.
            val account = session.account
            val viewerId = if (account != null && account.login.equals(webLogin.login.value, ignoreCase = true)) account.userId else withTimeoutOrNull(VIEWER_WAIT_MS) { webLogin.userId() }
            _open.value = ExtensionSession(extension, channelId, login, language, locale, dark, actions(channelId, viewerId), scope)
        }
    }

    fun closeExtension() {
        _open.value = null
        openScope?.cancel()
        openScope = null
    }

    private fun installed(channelId: String): Flow<List<ChannelExtension>> = flow {
        emit(emptyList())
        emit(
            catching { extensionsGql.installed(channelId) }.orElse { e ->
                DebugLog.warn("extensions", "The channel's extensions aren't available: ${e.javaClass.simpleName}")
                emptyList()
            },
        )
    }

    private fun actions(channelId: String, webUserId: String?) = object : ExtensionActions {
        override val viewerId get() = webUserId?.takeIf { webLogin.token != null }
        override suspend fun renewed(extension: ChannelExtension) = extensionsGql.installed(channelId).firstOrNull { it.clientId == extension.clientId }
        override suspend fun products(extension: ChannelExtension): List<ExtensionProduct> = extensionsGql.products(extension)
        override fun listen(topic: String, extension: ChannelExtension): Flow<HermesEvent> =
            // Purchases are one of Twitch's own topics, the rest the extension's.
            if (topic.startsWith("channel-ext-")) hermes.topic(topic, extensionToken = extension.token) else hermes.topic(topic)
        override fun ownPurchases(topic: String) = hermes.topic(topic, auth = true)
        override suspend fun follow(login: String): Boolean {
            val id = directory.user(login)?.id ?: return false
            return follows.follow(id) == FollowResult.Success
        }
        override suspend fun offer(extension: ChannelExtension, sku: String): BitsOffer? = viewer.offerInExtension(channelId, extension.clientId, sku)
        override suspend fun spend(offer: BitsOffer): BitsResult = viewer.useBitsInExtension(offer.transactionId)
        override suspend fun shareIdentity(extension: ChannelExtension) = viewer.linkExtension(channelId, extension.clientId, extension.token, show = true)
    }

    companion object {
        private const val KEEP_MS = 20_000L
        private const val VIEWER_WAIT_MS = 5_000L

        /** The strip's pages in their order: what runs out first, then what is always there. */
        internal fun items(events: EventsNow, extensions: List<ChannelExtension>, channelId: String, nowMs: Long): List<EventItem> = buildList {
            val now = events.now
            now.gifts?.takeIf { !it.over(nowMs) }?.let { add(EventItem.Gifts(it, events.book.giftEvent(nowMs))) }
            events.bars.forEach { add(EventItem.Bar(it)) }
            now.sponsors.filter { it.endsAtMillis.let { end -> end == null || end > nowMs } }.forEach { add(EventItem.Sponsored(it)) }
            now.charity?.let { add(EventItem.Charity(it)) }
            now.goals.forEach { add(EventItem.Goal(it)) }
            now.leaderboards.filter { it.rows.isNotEmpty() }.forEach { add(EventItem.Board(it, channelId)) }
            if (extensions.isNotEmpty()) add(EventItem.Extensions(extensions, channelId))
        }
    }
}

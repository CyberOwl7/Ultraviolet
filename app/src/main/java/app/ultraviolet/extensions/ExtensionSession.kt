package app.ultraviolet.extensions

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.extensions.BitsOffer
import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.twitch.extensions.ExtensionAsk
import app.ultraviolet.twitch.extensions.ExtensionHost
import app.ultraviolet.twitch.extensions.ExtensionProduct
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.publicapi.BitsResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** What an open extension can have done for it at Twitch. */
interface ExtensionActions {
    /** [extension] again with new tokens, or null. */
    suspend fun renewed(extension: ChannelExtension): ChannelExtension?
    suspend fun products(extension: ChannelExtension): List<ExtensionProduct>
    fun listen(topic: String, extension: ChannelExtension): Flow<HermesEvent>
    /** The [topic] of what the viewer buys themselves. */
    fun ownPurchases(topic: String): Flow<HermesEvent>
    suspend fun follow(login: String): Boolean
    /** The price, before anything is spent. */
    suspend fun offer(extension: ChannelExtension, sku: String): BitsOffer?
    suspend fun spend(offer: BitsOffer): BitsResult
    suspend fun shareIdentity(extension: ChannelExtension): Pair<String, String>?
    /** The user ID of the twitch.tv login, or null: then nothing can be followed, bought or shared. */
    val viewerId: String?
}

/** Something only the viewer can agree to; an extension never gets it by asking. */
sealed interface ExtensionQuestion {
    data class Follow(val login: String) : ExtensionQuestion
    data class UseBits(val offer: BitsOffer, val product: ExtensionProduct) : ExtensionQuestion
    data object ShareIdentity : ExtensionQuestion
}

/**
 * One open extension: answers what its page asks ([heard]) with messages for it ([messages]), brings it the live messages it
 * listens to, renews its tokens, and puts to the viewer what costs something or tells who they are ([question]). Without
 * Android in it (unit-tested); the page is ui/extensions/ExtensionPage.kt. All of it runs on [scope]'s thread.
 */
class ExtensionSession(
    first: ChannelExtension,
    private val channelId: String,
    channelLogin: String,
    language: String,
    locale: String,
    dark: Boolean,
    private val actions: ExtensionActions,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Around the page: what it is told about the stream. */
    data class Surroundings(val game: String? = null, val playing: Boolean = true, val width: Int = 320, val height: Int = 480)

    enum class Phase { Starting, Running }

    var extension = first
        private set
    private val host = ExtensionHost(first, channelId, channelLogin, language, locale, dark)
    private val _messages = MutableSharedFlow<JsonObject>(extraBufferCapacity = 256)
    val messages: SharedFlow<JsonObject> = _messages.asSharedFlow()
    private val _question = MutableStateFlow<ExtensionQuestion?>(null)
    val question: StateFlow<ExtensionQuestion?> = _question.asStateFlow()
    private val _phase = MutableStateFlow(Phase.Starting)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    /** It asks to be closed, or for the page where the viewer can subscribe. */
    val wishes = MutableSharedFlow<ExtensionAsk>(extraBufferCapacity = 4)
    /** Why something the viewer agreed to didn't work (for a note). */
    val refusals = MutableSharedFlow<BitsResult>(extraBufferCapacity = 4)

    private var surroundings = Surroundings()
    private var products = emptyList<ExtensionProduct>()
    private val listening = HashMap<String, Job>()
    private var renewing: Job? = null
    private var starting: Job? = null
    private var asking: Job? = null

    fun surroundings(new: Surroundings) {
        if (new == surroundings) return
        surroundings = new
        if (_phase.value == Phase.Running) context()
    }

    /** The page is made anew (the phone turned): it starts from the beginning. */
    fun restart() {
        starting?.cancel()
        renewing?.cancel()
        listening.values.forEach { it.cancel() }
        listening.clear()
        _phase.value = Phase.Starting
    }

    fun heard(json: String) {
        when (val ask = ExtensionHost.read(json)) {
            null -> Unit
            ExtensionAsk.FrameReady -> send(host.start())
            ExtensionAsk.Loaded -> start()
            is ExtensionAsk.Listen -> listen(ask.target)
            is ExtensionAsk.Unlisten -> listening.remove(ask.target)?.cancel()
            is ExtensionAsk.Follow -> if (actions.viewerId == null) send(host.followed(ask.login, false)) else put(ExtensionQuestion.Follow(ask.login))
            is ExtensionAsk.UseBits -> offer(ask.sku)
            ExtensionAsk.ShareIdentity -> if (actions.viewerId != null && !extension.linked) put(ExtensionQuestion.ShareIdentity)
            ExtensionAsk.Subscribe, ExtensionAsk.Minimize -> wishes.tryEmit(ask)
        }
    }

    /** The tokens were read with the channel, maybe hours ago: old ones are renewed before the extension gets them. */
    private fun start() {
        starting?.cancel()
        val left = extension.expiresAtMillis?.let { it - now() }
        if (left == null || left > RENEW_BEFORE_MS) return started()
        starting = scope.launch {
            withTimeoutOrNull(START_WAIT_MS) { catching { actions.renewed(extension) }.getOrNull() }?.let { extension = it }
            started()
        }
    }

    private fun started() {
        DebugLog.log(TAG, "Extension ${extension.name} runs")
        send(host.bootstrap(extension))
        _phase.value = Phase.Running
        context()
        send(host.visible(true))
        if (extension.bits) {
            scope.launch {
                products = runCatching { actions.products(extension) }.getOrDefault(emptyList())
                send(host.products(products))
            }
            purchases()
        }
        renew()
    }

    private fun context() = send(host.context(surroundings.game, surroundings.playing, muted = false, surroundings.width, surroundings.height))

    private fun send(message: JsonObject) {
        _messages.tryEmit(message)
    }

    // ---- Live messages -------------------------------------------------------------------------------------------

    private fun listen(target: String) {
        if (target in listening) return
        val topic = host.topic(target) ?: return
        if (listening.size >= MAX_TOPICS) return send(host.cannotListen(target, "Too many topics"))
        listening[target] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            actions.listen(topic, extension).collect { e ->
                when (e) {
                    is HermesEvent.Message -> send(host.heard(target, e.payload))
                    is HermesEvent.Refused -> send(host.cannotListen(target, e.code))
                    is HermesEvent.Subscribed -> Unit
                }
            }
        }
    }

    /** What is bought with Bits in it: everybody's, and with their receipt the viewer's own. */
    private fun purchases() {
        val viewer = actions.viewerId
        val (all, own) = host.purchases(viewer)
        fun follow(name: String, events: Flow<HermesEvent>, mine: Boolean) {
            listening.remove(name)?.cancel()
            listening[name] = scope.launch {
                events.collect { e ->
                    val payload = (e as? HermesEvent.Message)?.payload ?: return@collect
                    val bought = host.purchased(payload["data"] as? JsonObject ?: payload, products, viewer)
                    // The viewer's own come on both: the one with the receipt counts.
                    if (mine || bought["initiator"]?.toString() != "\"current_user\"") send(bought)
                }
            }
        }
        follow(ALL_PURCHASES, actions.listen(all, extension), mine = false)
        if (own != null) follow(OWN_PURCHASES, actions.ownPurchases(own), mine = true)
    }

    /** Tokens run out after a while: new ones a little before. */
    private fun renew() {
        renewing?.cancel()
        renewing = scope.launch {
            while (true) {
                val left = extension.expiresAtMillis?.let { it - now() } ?: return@launch
                delay((left - RENEW_BEFORE_MS).coerceAtLeast(RENEW_AGAIN_MS))
                val new = runCatching { actions.renewed(extension) }.getOrNull() ?: continue
                use(new)
            }
        }
    }

    private fun use(new: ChannelExtension) {
        extension = new
        send(host.newAuth(new))
        // The live topics go by the new token from their next connection on (HermesClient keeps the newest one).
        val again = listening.keys.filter { it != ALL_PURCHASES && it != OWN_PURCHASES }
        again.forEach { target ->
            val old = listening.remove(target)
            listen(target)
            old?.cancel()
        }
    }

    // ---- What the viewer is asked --------------------------------------------------------------------------------

    /** One question at a time: an extension that asks in a loop doesn't get to pile them up. */
    private fun put(q: ExtensionQuestion): Boolean = _question.compareAndSet(null, q).also { if (!it) refuse(q) }

    private fun offer(sku: String) {
        val product = products.firstOrNull { it.sku == sku }
        if (!extension.bits || product == null || actions.viewerId == null) {
            if (extension.bits && product != null) refusals.tryEmit(BitsResult.Refused(NO_LOGIN))
            return send(host.bitsUsed(agreed = false, used = false, balance = null))
        }
        if (asking?.isActive == true || _question.value != null) return send(host.bitsUsed(agreed = false, used = false, balance = null))
        asking = scope.launch {
            val offer = runCatching { actions.offer(extension, sku) }.getOrNull()
            if (offer == null) {
                refusals.tryEmit(BitsResult.Failed("No offer"))
                send(host.bitsUsed(agreed = false, used = false, balance = null))
            } else {
                put(ExtensionQuestion.UseBits(offer, product))
            }
        }
    }

    /** The viewer said yes ([yes]) or no to [q]. */
    fun answer(q: ExtensionQuestion, yes: Boolean) {
        if (!_question.compareAndSet(q, null)) return // answered already: a second tap must not pay twice
        if (!yes) return refuse(q)
        scope.launch {
            when (q) {
                is ExtensionQuestion.Follow -> send(host.followed(q.login, runCatching { actions.follow(q.login) }.getOrDefault(false)))
                is ExtensionQuestion.UseBits -> {
                    val result = actions.spend(q.offer)
                    DebugLog.log(TAG, "Bits used in an extension: ${result::class.simpleName}")
                    if (result !is BitsResult.Sent) refusals.tryEmit(result)
                    send(host.bitsUsed(agreed = true, used = result is BitsResult.Sent, balance = (result as? BitsResult.Sent)?.balance))
                }
                ExtensionQuestion.ShareIdentity -> {
                    val tokens = runCatching { actions.shareIdentity(extension) }.getOrNull()
                    if (tokens == null) refusals.tryEmit(BitsResult.Failed("Not linked"))
                    else use(extension.copy(token = tokens.first, helixToken = tokens.second))
                }
            }
        }
    }

    private fun refuse(q: ExtensionQuestion) {
        when (q) {
            is ExtensionQuestion.Follow -> send(host.followed(q.login, false))
            is ExtensionQuestion.UseBits -> send(host.bitsUsed(agreed = false, used = false, balance = q.offer.balance))
            ExtensionQuestion.ShareIdentity -> Unit
        }
    }

    companion object {
        private const val TAG = "extensions"
        /** The code in [refusals] for: that needs the twitch.tv login. */
        const val NO_LOGIN = "NO_LOGIN"
        private const val MAX_TOPICS = 20
        private const val ALL_PURCHASES = "purchases"
        private const val OWN_PURCHASES = "own purchases"
        internal const val RENEW_BEFORE_MS = 5 * 60_000L
        internal const val RENEW_AGAIN_MS = 60_000L
        /** How long a start waits for new tokens. */
        private const val START_WAIT_MS = 8_000L
    }
}

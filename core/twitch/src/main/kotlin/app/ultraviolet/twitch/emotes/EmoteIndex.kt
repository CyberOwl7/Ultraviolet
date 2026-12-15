package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment

/**
 * The third-party emotes usable in one channel, and the lookup that turns words in chat into them.
 *
 * When several sets have an emote of the same name, the first one wins in Chatterino's order: channel 7TV >
 * channel BTTV > channel FFZ > global 7TV > global BTTV > global FFZ. Sets may be given in any order.
 * [failed] lists providers whose emotes couldn't be loaded this time (shown to the user once).
 */
class EmoteIndex(unordered: List<EmoteSet>, val failed: Set<EmoteProvider> = emptySet()) {
    /** The sets in precedence order. */
    val sets: List<EmoteSet> = unordered.sortedWith(compareBy({ !it.channel }, { it.provider.ordinal }))

    private val byName: Map<String, Emote> = HashMap<String, Emote>().apply {
        for (set in sets) for (emote in set.emotes) putIfAbsent(emote.name, emote)
    }

    /** Every usable emote once (the one that wins for its name), in precedence order. */
    val all: List<Emote> by lazy { sets.flatMap { it.emotes }.filter { byName[it.name] === it } }

    val isEmpty: Boolean get() = byName.isEmpty()

    operator fun get(name: String): Emote? = byName[name]

    fun resolve(event: ChatEvent): ChatEvent = when {
        isEmpty -> event
        event is ChatEvent.Message -> event.copy(message = resolve(event.message))
        event is ChatEvent.Notice && event.userMessage != null -> event.copy(userMessage = resolve(event.userMessage))
        else -> event
    }

    fun resolve(message: ChatMessage): ChatMessage {
        val fragments = resolve(message.fragments)
        return if (fragments === message.fragments) message else message.copy(fragments = fragments)
    }

    /**
     * Splits text fragments on whitespace and turns words that are exactly an emote's name (case-sensitive, no
     * punctuation stripped, like Chatterino) into [Fragment.ThirdPartyEmote]. Whitespace stays in the text
     * fragments around them. Twitch's own emotes, mentions and cheers are left alone. Returns [fragments] itself
     * when nothing matched, so callers can skip copying.
     */
    fun resolve(fragments: List<Fragment>): List<Fragment> {
        if (isEmpty) return fragments
        var out: MutableList<Fragment>? = null
        for ((index, fragment) in fragments.withIndex()) {
            val split = (fragment as? Fragment.Text)?.let { split(it.text) }
            if (split != null) {
                val list = out ?: ArrayList<Fragment>(fragments.size + 4).apply { addAll(fragments.subList(0, index)) }
                list.addAll(split)
                out = list
            } else {
                out?.add(fragment)
            }
        }
        return out ?: fragments
    }

    /** The pieces of [text] with emotes cut out, or null when it contains none. */
    private fun split(text: String): List<Fragment>? {
        var out: MutableList<Fragment>? = null
        var textStart = 0
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) {
                i++
                continue
            }
            var end = i
            while (end < text.length && !text[end].isWhitespace()) end++
            val word = text.substring(i, end)
            val emote = byName[word]
            if (emote != null) {
                val pieces = out ?: ArrayList<Fragment>().also { out = it }
                if (textStart < i) pieces += Fragment.Text(text.substring(textStart, i))
                pieces += Fragment.ThirdPartyEmote(word, emote)
                textStart = end
            }
            i = end
        }
        val pieces = out ?: return null
        if (textStart < text.length) pieces += Fragment.Text(text.substring(textStart))
        return pieces
    }

    /**
     * This index with [provider]'s channel set changed live: emotes with an ID in [removedIds] or in [replaced] go,
     * then [replaced] (renamed ones) and [added] come in. A channel set is created if there was none.
     */
    fun withChannelChanges(provider: EmoteProvider, added: List<Emote>, removedIds: Collection<String>, replaced: List<Emote> = emptyList()): EmoteIndex {
        val drop = removedIds.toHashSet() + replaced.map { it.id }
        val old = sets.firstOrNull { it.channel && it.provider == provider }
        val kept = old?.emotes.orEmpty().filter { it.id !in drop }
        val keptIds = kept.mapTo(HashSet()) { it.id }
        val emotes = kept + (replaced + added).filter { keptIds.add(it.id) }
        val others = sets.filter { it !== old }
        return EmoteIndex(others + EmoteSet(provider, channel = true, emotes = emotes), failed)
    }

    companion object {
        val Empty = EmoteIndex(emptyList())
    }
}

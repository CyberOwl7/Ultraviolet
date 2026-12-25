package app.ultraviolet.emotes

import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteCatalog
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteMatch
import app.ultraviolet.twitch.emotes.rankEmotes

/** The word at a cursor: [start] until [end] (whitespace on either side), [typed] the part before the cursor. */
data class WordAt(val start: Int, val end: Int, val typed: String)

/** The word around [cursor] in [text] (see [WordAt]); null when [cursor] is outside the text. */
fun wordAt(text: String, cursor: Int): WordAt? {
    if (cursor !in 0..text.length) return null
    var start = cursor
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    var end = cursor
    while (end < text.length && !text[end].isWhitespace()) end++
    val typed = text.substring(start, cursor)
    return WordAt(start, end, typed)
}

/**
 * The word under the cursor that emote suggestions are for: [start] until [end] in the text, matched by [prefix].
 * [colon]: typed after a ":", so asked for on purpose (looser matches are suggested too).
 */
data class EmoteQuery(val start: Int, val end: Int, val prefix: String, val colon: Boolean = false)

/**
 * The emote name being typed at [cursor], if suggestions should show: anything after a ":" (the colon is replaced
 * too; nothing yet: an empty prefix, for the usual ones), and with [plainWords] (the default; Settings › Chat ›
 * "Suggest without @ or :") any word of at least two characters, or a digit ("4" for 4Head). Mentions and commands don't count.
 */
fun emoteQueryAt(text: String, cursor: Int, plainWords: Boolean = true): EmoteQuery? {
    val (start, end, typed) = wordAt(text, cursor) ?: return null
    val prefix = when {
        typed.startsWith(':') -> typed.drop(1)
        plainWords && (typed.length >= 2 || typed.all { it.isDigit() } && typed.isNotEmpty()) && typed[0] != '@' && typed[0] != '/' -> typed
        else -> return null
    }
    return EmoteQuery(start, end, prefix, colon = typed.startsWith(':'))
}

/**
 * Emotes that fit [prefix] (any case), each name once, best first (see [rankEmotes]: how well the name matches, weighed
 * against what the user and the chat use). [loose] (typed after ":") also matches the starts of several words ("fgm" for
 * FeelsGoodMan), meanings ("laugh" for KEKW), typos and letters in order. Empty when the only match is the word itself, so
 * a finished emote name doesn't keep a row of one open.
 */
fun suggestEmotes(
    prefix: String,
    pool: List<Emote>,
    limit: Int = MAX_OFFERS,
    habits: EmoteHabits = EmoteHabits.None,
    loose: Boolean = false,
): List<Emote> {
    // A digit alone, more often a vote than an emote: only names starting with it.
    val names = if (!loose && prefix.length == 1) pool.asSequence().filter { it.name.startsWith(prefix, ignoreCase = true) } else pool.asSequence()
    val matches = rankEmotes(prefix, names, loose = loose, habits = habits).distinctBy { it.name }.take(limit)
    return if (matches.size == 1 && matches[0].name == prefix) emptyList() else matches
}

/** A suggested [emote]: picked, it takes the place of [start] until [end]. [typed]: what it was found by; empty when offered unasked. */
data class EmoteOffer(val emote: Emote, val start: Int, val end: Int, val typed: String = "")

/**
 * What to suggest at [cursor] in [text], best first:
 * - for a word being typed, the emotes that fit it ([suggestEmotes]), after those that fit it together with the words
 *   before it ("feels good" for FeelsGoodMan: keyboards like to split names);
 * - after just ":", the ones used most, by the user and in this chat right now;
 * - right after an emote (with [plainWords]), the same again, what the user usually sends after it, and the overlay
 *   emotes that go on top of it.
 */
fun offerEmotes(text: String, cursor: Int, catalog: EmoteCatalog, habits: EmoteHabits, plainWords: Boolean = true): List<EmoteOffer> {
    val query = emoteQueryAt(text, cursor, plainWords) ?: run {
        if (!plainWords) return emptyList()
        // One letter is no word to look for, but may go on a split name ("feels good m").
        val letter = wordAt(text, cursor)?.takeIf { it.typed.length == 1 } ?: return emotesAfter(text, cursor, catalog, habits)
        return splitName(text, EmoteQuery(letter.start, letter.end, letter.typed), catalog, habits)
    }
    // After another emote: what usually follows it is likelier.
    val before = text.substring(0, query.start).trimEnd().takeLastWhile { !it.isWhitespace() }
    val likely = catalog.named(before)?.let(habits::after) ?: habits
    if (query.prefix.isEmpty()) return likely.usual(catalog, MAX_OFFERS).map { EmoteOffer(it, query.start, query.end) }
    val split = splitName(text, query, catalog, likely)
    val word = suggestEmotes(query.prefix, catalog.usable, habits = likely, loose = query.colon)
        .map { EmoteOffer(it, query.start, query.end, query.prefix) }
    return if (split.isEmpty()) word else (split + word).distinctBy { it.emote.name }.take(MAX_OFFERS)
}

/** Emotes whose name is [query]'s word and one or two words before it, written as one. */
private fun splitName(text: String, query: EmoteQuery, catalog: EmoteCatalog, habits: EmoteHabits): List<EmoteOffer> {
    if (query.colon || query.prefix.any { !it.isLetterOrDigit() }) return emptyList()
    var found = emptyList<EmoteOffer>()
    var start = query.start
    var joined = query.prefix
    val joints = ArrayList<Int>() // where in [joined] each later word starts
    repeat(MAX_SPLIT - 1) {
        if (start < 2 || text[start - 1] != ' ') return found
        val before = wordAt(text, start - 1)?.typed.orEmpty()
        val word = before.removePrefix(":")
        // An emote already, or no part of a name (a letter alone; a digit may be, "4 head"): it doesn't belong to this one.
        if (word.isEmpty() || (word.length < 2 && !word[0].isDigit()) || word.any { !it.isLetterOrDigit() } || catalog.named(word) != null) return found
        start -= before.length + 1
        for (i in joints.indices) joints[i] += word.length
        joints += word.length
        joined = word + joined
        if (joined.length >= if (joined.any { it.isDigit() }) MIN_JOINED_NUMBER else MIN_JOINED) {
            val spelled = EmoteMatch.spellings(joined) // "five head" for 5Head
            val fits = catalog.usable.asSequence().filter { e ->
                (e.name.startsWith(joined, ignoreCase = true) &&
                    (joints.all { EmoteMatch.isWordStart(e.name, it) } || !EmoteMatch.typedCapitals(e.name))) ||
                    spelled.any { e.name.startsWith(it, ignoreCase = true) }
            }
            // More words are the better match: they go first.
            found = rankEmotes(joined, fits, habits = habits).take(MAX_JOINED).map { EmoteOffer(it, start, query.end, joined) } + found
        }
        if (before != word) return found
    }
    return found
}

/** What goes with the emote that was just finished before [cursor] (see [offerEmotes]); empty after anything else. */
private fun emotesAfter(text: String, cursor: Int, catalog: EmoteCatalog, habits: EmoteHabits): List<EmoteOffer> {
    if (cursor !in 1..text.length || !text[cursor - 1].isWhitespace() || (cursor < text.length && !text[cursor].isWhitespace())) return emptyList()
    val name = text.substring(0, cursor).trimEnd().takeLastWhile { !it.isWhitespace() }
    val emote = catalog.named(name) ?: return emptyList()
    // Some emotes are called like a word or a number ("hi", "2"): only when it is one the user sends.
    if ((name.all { it.isLowerCase() } || name.all { it.isDigit() }) && !habits.knows(emote)) return emptyList()
    val next = habits.usage.followers[emote.name].orEmpty().mapNotNull(catalog::named)
    val overlays = if (emote.zeroWidth) emptyList() else catalog.overlays.sortedByDescending { habits.score(it) }.take(MAX_OVERLAYS)
    return (listOf(emote) + next + overlays).distinctBy { it.name }.map { EmoteOffer(it, cursor, cursor) }
}

/**
 * The emote for a ":name:" that was just closed at [cursor] (any case, as other chat apps do it), or null: [text] is
 * [before] with that last ":" typed.
 */
fun closedEmote(before: String, text: String, cursor: Int, catalog: EmoteCatalog, habits: EmoteHabits): EmoteOffer? {
    if (text.length != before.length + 1 || cursor !in 3..text.length || text[cursor - 1] != ':') return null
    if (!text.startsWith(before.substring(0, cursor - 1)) || !text.endsWith(before.substring(cursor - 1))) return null
    val (start, end, typed) = wordAt(text, cursor) ?: return null
    if (end != cursor || typed.length < 3 || typed[0] != ':') return null
    val name = typed.substring(1, typed.length - 1)
    val emote = catalog.named(name)
        ?: rankEmotes(name, catalog.usable.asSequence().filter { it.name.equals(name, ignoreCase = true) }, habits = habits).firstOrNull()
        ?: return null
    return EmoteOffer(emote, start, end, name)
}

private const val MAX_OFFERS = 30

/** Words one emote name may have been split into. */
private const val MAX_SPLIT = 3

/** Characters the split words need together (fewer with a number in them), and how many emotes they suggest. */
private const val MIN_JOINED = 5
private const val MIN_JOINED_NUMBER = 3
private const val MAX_JOINED = 5

private const val MAX_OVERLAYS = 6

/**
 * [text] with [start] until [end] replaced by [name], with a space before it if it would stick to the previous
 * word and one after it. Returns the new text and where the cursor goes (after that space), within [maxLength].
 */
fun insertEmote(text: String, start: Int, end: Int, name: String, maxLength: Int = 500): Pair<String, Int> {
    val before = text.substring(0, start)
    val after = text.substring(end)
    val lead = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
    val trail = if (after.startsWith(' ')) "" else " "
    val result = (before + lead + name + trail + after).take(maxLength)
    return result to (before.length + lead.length + name.length + 1).coerceAtMost(result.length)
}

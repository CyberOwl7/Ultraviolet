package app.ultraviolet.emotes

import app.ultraviolet.twitch.emotes.Emote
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
 * too), and with [plainWords] (the default; Settings › Chat › "Suggest without @ or :") any word of at least two
 * characters. Mentions and commands don't count.
 */
fun emoteQueryAt(text: String, cursor: Int, plainWords: Boolean = true): EmoteQuery? {
    val (start, end, typed) = wordAt(text, cursor) ?: return null
    val prefix = when {
        typed.startsWith(':') -> typed.drop(1).takeIf { it.isNotEmpty() }
        plainWords && typed.length >= 2 && typed[0] != '@' && typed[0] != '/' -> typed
        else -> null
    } ?: return null
    return EmoteQuery(start, end, prefix, colon = typed.startsWith(':'))
}

/**
 * Emotes whose name matches [prefix] (any case), each name once, best matches first: the whole name, then names
 * starting with it, then a word inside the name starting with it ("wait" for KEKWait), then (from three characters)
 * anywhere in the name. [loose] (typed after ":") also matches the starts of several words ("fgm" for FeelsGoodMan)
 * and letters in order. Within each: exact case, then the ones the user sent most ([counts], by Emote.key), then
 * shorter names (see [rankEmotes]). Empty when the only match is the word itself, so a finished emote name doesn't
 * keep a row of one open.
 */
fun suggestEmotes(
    prefix: String,
    pool: List<Emote>,
    limit: Int = 30,
    counts: Map<String, Int> = emptyMap(),
    loose: Boolean = false,
): List<Emote> {
    val matches = rankEmotes(prefix, pool.asSequence().filter { EmoteMatch.mayMatch(it.name, prefix) }.distinctBy { it.name }, loose = loose, counts = counts).take(limit)
    return if (matches.size == 1 && matches[0].name == prefix) emptyList() else matches
}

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

package app.ultraviolet.chat

/**
 * Whether a regular expression could take longer on one chat message than the app may stand still (a match can't be
 * stopped once it runs): on a message that nearly fits, some try every way to split it up. Refused are
 *
 * - a repeated group that repeats something itself: `(a+)+`, `(\w+\s?)*`;
 * - a repeated group that can fit the same text in more than one way: `(a|aa)+`, `(\w|\d)*`, `(aa?)+`;
 * - more than two loose repeats, as in `.*a.*b.*c`: one whose end what follows doesn't settle. In `\d+\.\d+` it does
 *   (no digit is a dot), in `\w+a` it doesn't. Three take 20 seconds for a message of 500 times the same letter.
 *
 * On the safe side: some refused ones would do. Pure, unit-tested.
 */
internal object SlowPatterns {
    /** How often a part comes: [Some] is a number of times that isn't fixed (`?`, `{2,4}`), [Many] has no end near. */
    private enum class Times { Fixed, Some, Many }

    private sealed interface Token {
        data object Open : Token
        data object Bar : Token
        data class Close(val times: Times) : Token
        /** One character or one of a kind: [text] as written; [literal]: that very character. */
        data class Part(val text: String, val literal: Boolean, val times: Times) : Token
    }

    /** [loose]: how many loose repeats are let through. */
    fun slow(regex: String, loose: Int = 2): Boolean {
        val tokens = tokens(regex)
        val groups = ArrayDeque<Int>() // where each group still open starts
        var found = 0
        tokens.forEachIndexed { i, t ->
            when (t) {
                Token.Open -> groups.addLast(i)
                Token.Bar -> if (groups.isEmpty()) found = 0 // one or the other
                is Token.Close -> {
                    val body = tokens.subList((groups.removeLastOrNull() ?: return@forEachIndexed) + 1, i)
                    if (t.times == Times.Many) {
                        if (body.any { it is Token.Part && it.times == Times.Many || it is Token.Close && it.times == Times.Many } || !oneWay(body)) return true
                        if (i < tokens.lastIndex) found++
                    }
                }
                is Token.Part -> if (t.times == Times.Many) {
                    // Nothing after it: it takes all it can, and that's that.
                    val next = tokens.getOrNull(i + 1)
                    if (next != null && !(next is Token.Part && next.times != Times.Some && apart(t, next))) found++
                }
            }
            if (found > loose) return true
        }
        return false
    }

    /** Whether text made of repeats of the group [body] can be taken apart in one way only (a "no" may be wrong). */
    private fun oneWay(body: List<Token>): Boolean {
        val varying = body.count { it is Token.Part && it.times != Times.Fixed || it is Token.Close && it.times != Times.Fixed }
        val choices = body.any { it is Token.Bar }
        if (!choices && varying == 0) return true // always as long
        if (body.any { it is Token.Open }) return false
        if (!choices) {
            // As in (ha ?)+: every repeat shows by its first letter.
            val parts = body.filterIsInstance<Token.Part>()
            val first = parts.first()
            return varying == 1 && first.times == Times.Fixed && parts.all { it.literal } && parts.drop(1).none { it.text == first.text }
        }
        if (varying > 0) return false
        // As in (haha|lol)+: which one it is shows from how it starts.
        val starts = mutableListOf(StringBuilder())
        var reading = true
        body.forEach { t ->
            if (t is Token.Bar) {
                starts += StringBuilder()
                reading = true
            } else if (reading && t is Token.Part && t.literal) {
                starts.last().append(t.text)
            } else {
                reading = false
            }
        }
        return starts.indices.all { a -> starts.indices.all { b -> a == b || !starts[a].startsWith(starts[b]) } }
    }

    /** Whether surely no character fits both [a] and [b]. */
    private fun apart(a: Token.Part, b: Token.Part): Boolean = when {
        a.literal && b.literal -> a.text != b.text
        a.literal -> apart(b, a)
        b.literal -> KINDS[a.text]?.let { fits -> !fits(b.text[0]) && !fits(b.text[0].uppercaseChar()) } ?: false
        else -> setOf(a.text, b.text) in APART
    }

    private val KINDS: Map<String, (Char) -> Boolean> = mapOf(
        "\\w" to { it.isLetterOrDigit() || it == '_' },
        "\\d" to { it.isDigit() },
        "\\s" to { it.isWhitespace() },
        "\\S" to { !it.isWhitespace() },
    )
    private val APART = setOf(
        setOf("\\w", "\\s"), setOf("\\d", "\\s"), setOf("\\S", "\\s"), setOf("\\w", "\\W"), setOf("\\d", "\\D"), setOf("\\d", "\\W"),
    )

    private fun tokens(regex: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0

        /** The quantifier at [i], if there is one. */
        fun times(): Times {
            val times = when (regex.getOrNull(i)) {
                '?' -> Times.Some.also { i++ }
                '*', '+' -> Times.Many.also { i++ }
                '{' -> {
                    val m = COUNT.matchAt(regex, i) ?: return Times.Fixed
                    i = m.range.last + 1
                    val least = m.groupValues[1].toIntOrNull() ?: MANY
                    val open = m.groupValues[2].isNotEmpty()
                    val most = if (open) m.groupValues[3].toIntOrNull() ?: MANY else least
                    if (most >= MANY) Times.Many else if (most != least) Times.Some else Times.Fixed
                }
                else -> return Times.Fixed
            }
            if (i < regex.length && (regex[i] == '?' || regex[i] == '+')) i++ // lazy or possessive
            return times
        }

        fun part(text: String, literal: Boolean) {
            out += Token.Part(if (literal) text.lowercase() else text, literal, times())
        }

        while (i < regex.length) {
            when (val c = regex[i]) {
                '\\' -> {
                    val next = regex.getOrNull(i + 1)
                    if (next == 'Q') { // taken as written, up to \E
                        val end = regex.indexOf("\\E", i + 2).let { if (it < 0) regex.length else it }
                        val quoted = regex.substring(i + 2, end)
                        i = minOf(end + 2, regex.length)
                        quoted.dropLast(1).forEach { out += Token.Part(it.lowercase(), true, Times.Fixed) }
                        quoted.lastOrNull()?.let { part(it.toString(), true) }
                    } else {
                        val start = i
                        i = minOf(i + 2, regex.length)
                        if (next != null && next in "pPxN" && regex.getOrNull(i) == '{') i = regex.indexOf('}', i).let { if (it < 0) regex.length else it + 1 }
                        val symbol = next != null && !next.isLetterOrDigit()
                        part(if (symbol) next.toString() else regex.substring(start, i), literal = symbol)
                    }
                }
                '[' -> {
                    val start = i++
                    if (regex.getOrNull(i) == '^') i++
                    if (regex.getOrNull(i) == ']') i++
                    while (i < regex.length && regex[i] != ']') i += if (regex[i] == '\\') 2 else 1
                    i = minOf(i + 1, regex.length)
                    part(regex.substring(start, i), literal = false)
                }
                '(' -> {
                    i = GROUP.matchAt(regex, i)!!.range.last + 1
                    out += Token.Open
                }
                ')' -> {
                    i++
                    out += Token.Close(times())
                }
                '|' -> {
                    i++
                    out += Token.Bar
                }
                '.' -> {
                    i++
                    part(".", literal = false)
                }
                '^' -> i++
                '$' -> { // no character of its own, but one more thing that may not fit
                    i++
                    out += Token.Part("$", literal = false, Times.Fixed)
                }
                else -> {
                    i++
                    part(c.toString(), literal = true)
                }
            }
        }
        return out
    }

    /** From that many times on a repeat counts as one without an end. */
    private const val MANY = 10
    private val COUNT = Regex("""\{(\d+)(,(\d*))?\}""")
    /** A group's start, with what sets its kind: `(`, `(?:`, `(?=`, `(?<!`, `(?<name>`, `(?i:`. */
    private val GROUP = Regex("""\((\?(<[=!]|<\w+>|[a-zA-Z-]*[:=!>]|[a-zA-Z-]+))?""")
}

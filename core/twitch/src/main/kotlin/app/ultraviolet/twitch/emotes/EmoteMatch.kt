package app.ultraviolet.twitch.emotes

/**
 * How well an emote name matches what was typed, for chat box suggestions and the picker's search. Lower [tier]s are
 * better matches; [rankEmotes] weighs them against the user's habits. Between equals, an earlier start ([at]) and a
 * tighter match ([spread]) win.
 *
 * Tiers, best first:
 * 0. the whole name ("lul" for LUL)
 * 1. the start of the name ("pog" for PogChamp)
 * 2. the start of a word inside the name ("champ" for PogChamp, "wait" for KEKWait, "jam" for catJAM's JAM)
 * 3. the start of the name but for its numbers: left out or put elsewhere ("moons" or "moons2" for moon2S, "head4" for
 *    4Head), standing for letters ("based" for B4SED), or spelled out ("fivehead" for 5Head, see [spellings])
 * 4. anywhere in the name ("ogch" for PogChamp); only from three characters, so short words don't match everything
 * 5. the starts of several words in order ("pc" or "pogch" for PogChamp, "fgm" for FeelsGoodMan); [loose] only
 * 6. a typo of the start of the name ("kapap" for Kappa, "pohch" for PogChamp); [loose] only, from four characters
 * 7. the letters in order with others between ("kkw" for KEKW); [loose] only, from three characters
 *
 * [exactCase]: as typed, not counting a capital the keyboard put on the first letter ("Kek" for kekHeim).
 */
data class EmoteMatch(val tier: Int, val exactCase: Boolean, val at: Int, val spread: Int = 0) {
    companion object {
        /** How [name] matches [query] (any case), or null when it doesn't. */
        fun of(name: String, query: String, loose: Boolean = false): EmoteMatch? {
            val q = query
            if (q.isEmpty()) return null
            if (!mayMatch(name, q)) {
                if (butForNumbers(name, q)) return EmoteMatch(NUMBERS, false, 0)
                return if (loose) typo(name, q)?.let { EmoteMatch(TYPO, false, 0, it) } else null
            }
            if (name.equals(q, ignoreCase = true)) return EmoteMatch(0, sameCase(name, 0, q), 0)
            if (name.startsWith(q, ignoreCase = true)) return EmoteMatch(1, sameCase(name, 0, q), 0)
            // Every place it occurs: the first one at a word's start wins, else the first one anywhere.
            var first = -1
            var i = name.indexOf(q, 1, ignoreCase = true)
            while (i >= 0) {
                if (first < 0) first = i
                if (isWordStart(name, i)) return EmoteMatch(2, sameCase(name, i, q), i)
                i = name.indexOf(q, i + 1, ignoreCase = true)
            }
            if (butForNumbers(name, q)) return EmoteMatch(NUMBERS, false, 0)
            if (first >= 0 && q.length >= MIN_INSIDE) return EmoteMatch(4, sameCase(name, first, q), first)
            if (!loose) return null
            if (q.length >= 2) wordStarts(name, q)?.let { return EmoteMatch(5, false, it) }
            typo(name, q)?.let { return EmoteMatch(TYPO, false, 0, it) }
            if (q.length >= MIN_INSIDE) inOrder(name, q)?.let { (at, spread) -> return EmoteMatch(7, false, at, spread) }
            return null
        }

        /**
         * Whether [q] is the start of [name] once numbers are taken lightly: digits read as the letters they stand for, or
         * letters and digits each in their own order wherever the digits are (none typed: any digits). From three characters,
         * two of them letters. Without allocating: asked for every emote on each keystroke.
         */
        private fun butForNumbers(name: String, q: String): Boolean {
            if (q.length < MIN_INSIDE || q.count { !it.isDigit() } < 2) return false
            return readsAs(name, q) || (name.any { it.isDigit() } && startsWithout(name, q))
        }

        /** Whether [name] starts with [q] with digits and the letters they look like taken as the same. */
        private fun readsAs(name: String, q: String): Boolean {
            if (name.length < q.length) return false
            for (i in q.indices) {
                val n = name[i]
                val t = q[i]
                if (!n.equals(t, ignoreCase = true) && !looksLike(n, t) && !looksLike(t, n)) return false
            }
            return true
        }

        private fun looksLike(digit: Char, letter: Char): Boolean = when (digit) {
            '0' -> letter == 'o' || letter == 'O'
            '1' -> letter == 'i' || letter == 'I' || letter == 'l' || letter == 'L'
            '3' -> letter == 'e' || letter == 'E'
            '4' -> letter == 'a' || letter == 'A'
            '5' -> letter == 's' || letter == 'S'
            '7' -> letter == 't' || letter == 'T'
            else -> false
        }

        /** Whether [name]'s letters start with [q]'s and its digits with [q]'s, each on their own. */
        private fun startsWithout(name: String, q: String): Boolean {
            var letter = 0
            var digit = 0
            for (c in q) {
                if (c.isDigit()) {
                    while (digit < name.length && !name[digit].isDigit()) digit++
                    if (digit == name.length || name[digit++] != c) return false
                } else {
                    while (letter < name.length && name[letter].isDigit()) letter++
                    if (letter == name.length || !name[letter++].equals(c, ignoreCase = true)) return false
                }
            }
            return true
        }

        /** [q] with its number written the other way ("fivehead" as "5head", "5head" as "fivehead"); usually none. */
        fun spellings(q: String): List<String> {
            val lower = q.lowercase()
            val digits = NUMBER_WORDS.mapIndexedNotNull { n, word -> if (word in lower) lower.replace(word, "$n") else null }
            // Whole numbers: "10" isn't a one and a zero.
            val words = NUMBER.replace(lower) { NUMBER_WORDS.getOrNull(it.value.toIntOrNull() ?: -1) ?: it.value }
            return (if (words == lower) digits else digits + words).filter { it.length > 1 }
        }

        private val NUMBER = Regex("\\d+")
        private val NUMBER_WORDS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

        /** Whether [name] has [q] at [at] in the same case; a lone capital at the start of [q] may be the keyboard's. */
        private fun sameCase(name: String, at: Int, q: String): Boolean {
            if (name.startsWith(q, at)) return true
            return q.length > 1 && q[0].isUpperCase() && !typedCapitals(q) && name.startsWith(q.substring(1), at + 1)
        }

        /** Whether [q] has capitals after its first letter, so its case is meant. */
        fun typedCapitals(q: String): Boolean = (1 until q.length).any { q[it].isUpperCase() }

        /**
         * Whether [query]'s letters are all in [name] in order (any case), as every tier but the typos needs. False for nearly all of a
         * channel's thousands of emotes on each keystroke, so it goes first, in one pass and without allocating.
         */
        fun mayMatch(name: String, query: String): Boolean {
            if (query.length > name.length) return false
            var n = 0
            for (c in query) {
                while (n < name.length && !name[n].equals(c, ignoreCase = true)) n++
                if (n++ >= name.length) return false
            }
            return true
        }

        /**
         * Whether a word of the name starts at [i]: after a non-letter ("_"), a lower-to-upper case change ("catJAM"),
         * the last capital before lowercase ("KEKWait"), or a change between letters and digits ("PepoG2").
         */
        fun isWordStart(name: String, i: Int): Boolean {
            if (i == 0) return true
            val c = name[i]
            val p = name[i - 1]
            if (!c.isLetterOrDigit()) return false
            if (!p.isLetterOrDigit()) return true
            if (c.isDigit() != p.isDigit()) return true
            if (c.isUpperCase() && p.isLowerCase()) return true
            return c.isUpperCase() && p.isUpperCase() && i + 1 < name.length && name[i + 1].isLowerCase()
        }

        /** Where [q] is the starts of two or more of [name]'s words in order (any case): the first word's position. */
        private fun wordStarts(name: String, q: String): Int? {
            val starts = name.indices.filter { isWordStart(name, it) && name[it].isLetterOrDigit() }
            if (starts.size < 2) return null
            // How many letters of q[qi..] word [part] starts with.
            fun common(qi: Int, part: Int): Int {
                val start = starts[part]
                val end = if (part + 1 < starts.size) starts[part + 1] else name.length
                var n = 0
                while (qi + n < q.length && start + n < end && name[start + n].equals(q[qi + n], ignoreCase = true)) n++
                return n
            }
            // From word [part] on, can q[qi..] be split into word starts? Backtracking, with each (qi, part) that failed
            // remembered: names with many one-letter words ("a_b_c_d_…") would otherwise take exponential time, and
            // this runs on every keystroke for every emote.
            val failed = HashSet<Int>()
            fun match(qi: Int, part: Int): Boolean {
                if (qi == q.length) return true
                val state = qi * (starts.size + 1) + part
                if (state in failed) return false
                for (p in part until starts.size) for (k in common(qi, p) downTo 1) if (match(qi + k, p + 1)) return true
                failed += state
                return false
            }
            // At least two words: one word alone is tier 1 or 2.
            for (p in starts.indices) for (k in minOf(common(0, p), q.length - 1) downTo 1) if (match(k, p + 1)) return starts[p]
            return null
        }

        /** [q]'s letters in [name] in order (any case), taken as early as possible: where it starts, and the gaps. */
        private fun inOrder(name: String, q: String): Pair<Int, Int>? {
            var at = -1
            var n = 0
            for (c in q) {
                while (n < name.length && !name[n].equals(c, ignoreCase = true)) n++
                if (n == name.length) return null
                if (at < 0) at = n
                n++
            }
            return at to (n - at - q.length)
        }

        /**
         * How many slips turn [q] into the start of [name] (any case): a letter too many, missing, wrong, or two swapped.
         * One is allowed from four letters, two from eight, and the first letter must be right; null when it takes more.
         */
        fun typo(name: String, q: String): Int? {
            val allowed = if (q.length >= 8) 2 else 1
            if (q.length < MIN_TYPO || name.length < q.length - allowed || !name[0].equals(q[0], ignoreCase = true)) return null
            val width = minOf(name.length, q.length + allowed)
            // Edit distance row by row, over the part of the name [q] could cover.
            var before = IntArray(width + 1)
            var last = IntArray(width + 1) { it }
            var row = IntArray(width + 1)
            for (i in 1..q.length) {
                row[0] = i
                var best = i
                for (j in 1..width) {
                    val same = q[i - 1].equals(name[j - 1], ignoreCase = true)
                    var d = minOf(last[j] + 1, row[j - 1] + 1, last[j - 1] + if (same) 0 else 1)
                    if (i > 1 && j > 1 && q[i - 1].equals(name[j - 2], ignoreCase = true) && q[i - 2].equals(name[j - 1], ignoreCase = true)) {
                        d = minOf(d, before[j - 2] + 1)
                    }
                    row[j] = d
                    if (d < best) best = d
                }
                if (best > allowed) return null
                val spare = before
                before = last
                last = row
                row = spare
            }
            return last.min().takeIf { it <= allowed }
        }

        /** Characters typed before a match in the middle of a word counts (fewer: almost every name would match). */
        const val MIN_INSIDE = 3

        /** Characters typed before a typo is looked for (fewer: one slip makes it any other word). */
        const val MIN_TYPO = 4

        /** The tier of a name that fits but for its numbers. */
        const val NUMBERS = 3

        /** The tier of a typo. */
        const val TYPO = 6
    }
}

/**
 * The emotes of [pool] that fit [query] (see [EmoteMatch]; any case), best first. How well the name matches counts most,
 * what the user and this chat use ([habits]) can lift an emote past a slightly better match (typing "jam" gives a
 * catJAM sent every day before a JAMMIES never used), and what was picked for the same letters before goes first. Between equals:
 * an earlier and tighter match, then shorter names.
 *
 * Emotes that mean the word typed count too ("laugh" for KEKW, see [EmoteMeanings]). Typos only when nothing better
 * matches. Without [loose] (a word that may not be about an emote at all), word starts, typos and meanings are only
 * looked for among the emotes the user has used.
 */
fun rankEmotes(
    query: String,
    pool: Sequence<Emote>,
    loose: Boolean = false,
    habits: EmoteHabits = EmoteHabits.None,
): List<Emote> {
    val meant = EmoteMeanings.namesFor(query, partial = loose)
    val case = if (EmoteMatch.typedCapitals(query)) MEANT_CASE else SAME_CASE
    val picked = habits.picked(query)
    val spelled = EmoteMatch.spellings(query)
    var sure = false // something matched better than a typo or scattered letters
    val found = ArrayList<Ranked>()
    for (emote in pool) {
        val strict = EmoteMatch.of(emote.name, query, loose)
        val match = (if (strict == null || strict.tier > EmoteMatch.NUMBERS) spelledOut(emote.name, spelled) else null)
            ?: strict
            ?: if (loose || query.length < EmoteMatch.MIN_INSIDE) null else {
                // Another first letter is neither a typo nor worth asking whether the user knows the emote, unless it is in order.
                val could = EmoteMatch.mayMatch(emote.name, query) || emote.name.startsWith(query[0], ignoreCase = true)
                if (could && habits.knows(emote)) EmoteMatch.of(emote.name, query, loose = true)?.takeIf { it.tier <= EmoteMatch.TYPO } else null
            }
        val means = (match == null || match.tier >= EmoteMatch.TYPO) && EmoteMeanings.fits(emote.name, meant) && (loose || habits.knows(emote))
        if (match == null && !means) continue
        val base = if (means) MEANING else BASE[match!!.tier]
        if (means || match!!.tier < EmoteMatch.TYPO) sure = true
        val score = base + (if (match?.exactCase == true) case else 0.0) + habits.score(emote) + (picked[emote.name] ?: picked[emote.key] ?: 0.0)
        found += Ranked(emote, score, match?.at ?: 0, match?.spread ?: 0, typo = !means && match?.tier == EmoteMatch.TYPO)
    }
    if (sure) found.removeAll { it.typo }
    return found.sortedWith(RANKED_ORDER).map { it.emote }
}

/** [name] starting with one of [spelled] (see [EmoteMatch.spellings]). */
private fun spelledOut(name: String, spelled: List<String>): EmoteMatch? =
    if (spelled.any { name.startsWith(it, ignoreCase = true) }) EmoteMatch(EmoteMatch.NUMBERS, false, 0) else null

private class Ranked(val emote: Emote, val score: Double, val at: Int, val spread: Int, val typo: Boolean)

private val RANKED_ORDER = compareByDescending<Ranked> { it.score }.thenBy { it.at }.thenBy { it.spread }.thenBy { it.emote.name.length }
    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.emote.name }

/**
 * What each [EmoteMatch.tier] is worth. [EmoteHabits.score] adds at most [EmoteHabits.MAX_SCORE]: enough to pass the next
 * tier or two, never the whole name.
 */
private val BASE = doubleArrayOf(115.0, 70.0, 55.0, 48.0, 35.0, 32.0, 18.0, 12.0)
private const val MEANING = 25.0
private const val SAME_CASE = 4.0
private const val MEANT_CASE = 12.0

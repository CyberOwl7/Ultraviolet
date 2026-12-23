package app.ultraviolet.twitch.emotes

/**
 * How well an emote name matches what was typed, for chat box suggestions and the picker's search. Lower [tier]s are
 * better matches; within a tier, [exactCase] and an earlier start ([at]) and a tighter match ([spread]) win.
 *
 * Tiers, best first:
 * 0. the whole name ("lul" for LUL)
 * 1. the start of the name ("pog" for PogChamp)
 * 2. the start of a word inside the name ("champ" for PogChamp, "wait" for KEKWait, "jam" for catJAM's JAM)
 * 3. anywhere in the name ("ogch" for PogChamp); only from three characters, so short words don't match everything
 * 4. the starts of several words in order ("pc" or "pogch" for PogChamp, "fgm" for FeelsGoodMan); [loose] only
 * 5. the letters in order with others between ("kkw" for KEKW); [loose] only, from three characters
 */
data class EmoteMatch(val tier: Int, val exactCase: Boolean, val at: Int, val spread: Int = 0) {
    companion object {
        /** How [name] matches [query] (any case), or null when it doesn't. */
        fun of(name: String, query: String, loose: Boolean = false): EmoteMatch? {
            val q = query
            if (q.isEmpty() || !mayMatch(name, q)) return null
            if (name.equals(q, ignoreCase = true)) return EmoteMatch(0, name == q, 0)
            if (name.startsWith(q, ignoreCase = true)) return EmoteMatch(1, name.startsWith(q), 0)
            // Every place it occurs: the first one at a word's start wins, else the first one anywhere.
            var first = -1
            var i = name.indexOf(q, 1, ignoreCase = true)
            while (i >= 0) {
                if (first < 0) first = i
                if (isWordStart(name, i)) return EmoteMatch(2, name.startsWith(q, i), i)
                i = name.indexOf(q, i + 1, ignoreCase = true)
            }
            if (first >= 0 && q.length >= MIN_INSIDE) return EmoteMatch(3, name.startsWith(q, first), first)
            if (!loose) return null
            if (q.length >= 2) wordStarts(name, q)?.let { return EmoteMatch(4, false, it) }
            if (q.length >= MIN_INSIDE) inOrder(name, q)?.let { (at, spread) -> return EmoteMatch(5, false, at, spread) }
            return null
        }

        /**
         * Whether [query]'s letters are all in [name] in order (any case), as every tier needs. False for nearly all of a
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

        /** Characters typed before a match in the middle of a word counts (fewer: almost every name would match). */
        const val MIN_INSIDE = 3
    }
}

/**
 * The emotes of [pool] whose name matches [query] (see [EmoteMatch]; any case), best first: by match tier, then exact
 * case, then [favorites], then the ones the user sent most ([counts], by Emote.key), then an earlier and tighter
 * match, then shorter names.
 */
fun rankEmotes(
    query: String,
    pool: Sequence<Emote>,
    loose: Boolean = false,
    counts: Map<String, Int> = emptyMap(),
    favorites: Set<String> = emptySet(),
): List<Emote> =
    pool.mapNotNull { e -> EmoteMatch.of(e.name, query, loose)?.let { e to it } }
        .sortedWith(
            compareBy<Pair<Emote, EmoteMatch>>(
                { it.second.tier },
                { !it.second.exactCase },
                { it.first.key !in favorites },
                { -(counts[it.first.key] ?: 0) },
                { it.second.at },
                { it.second.spread },
                { it.first.name.length },
                { it.first.name.lowercase() },
            ),
        )
        .map { it.first }
        .toList()

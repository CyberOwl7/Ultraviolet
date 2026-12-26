package app.ultraviolet.ui.channel

import app.ultraviolet.twitch.chat.Fragment

/**
 * A message's pieces spaced as Twitch's website shows them, for display only (the message's own text, which copying
 * uses, stays as sent):
 * - runs of spaces count as one, and there are none at the start (the website collapses them as all web pages do);
 * - a "word" made only of invisible characters is left out, so it doesn't leave a double gap. Bots and chat apps add
 *   one to get past Twitch's duplicate-message check (" ͏", Chatterino's U+E0000): "our ͏ socials".
 *
 * Invisible characters inside a word stay: the joiners of combined emoji, the selector that makes ❤️ coloured, the
 * tags inside flags like England's. So do spaces that aren't ASCII (no-break, ideographic, the braille blank of text
 * art, the Hangul filler), which the website keeps too, and direction marks, whose removal could reorder the text.
 */
object ChatSpacing {
    /**
     * [fragments] with their text pieces cleaned; the same list when nothing changes. [ownLine]: the pieces (with their
     * index) drawn on a line of their own, so the text after one starts a line.
     */
    fun forDisplay(fragments: List<Fragment>, ownLine: (Int, Fragment) -> Boolean = { _, _ -> false }): List<Fragment> {
        // The start counts as after a space: the line has "Name: " (or "Name ") before it, a card nothing.
        var afterSpace = true
        var changed = false
        val out = fragments.mapIndexed { i, f ->
            if (f !is Fragment.Text) {
                // Emotes, mentions, cheers and GIFs are kept as they are.
                if (ownLine(i, f)) afterSpace = true
                else if (f.text.isNotEmpty()) afterSpace = isSpace(f.text.last())
                return@mapIndexed f
            }
            // Never dropped, only emptied: an empty piece between two emotes still stacks a zero-width one (ChatText).
            val cleaned = clean(f.text, afterSpace)
            if (cleaned.isNotEmpty()) afterSpace = cleaned.last() == ' '
            if (cleaned == f.text) f else {
                changed = true
                Fragment.Text(cleaned)
            }
        }
        return if (changed) out else fragments
    }

    /** [text] with invisible-only words left out and runs of spaces as one; [afterSpace]: what's before ends in one. */
    fun clean(text: String, afterSpace: Boolean): String {
        val out = StringBuilder(text.length)
        var spaced = afterSpace
        var i = 0
        while (i < text.length) {
            if (isSpace(text[i])) {
                if (!spaced) {
                    out.append(' ')
                    spaced = true
                }
                i++
                continue
            }
            var end = i
            while (end < text.length && !isSpace(text[end])) end++
            if (!invisibleOnly(text, i, end)) {
                out.append(text, i, end)
                spaced = false
            }
            i = end
        }
        return out.toString()
    }

    /** The spaces web pages collapse (ASCII whitespace); no-break and other spaces are kept as they are. */
    private fun isSpace(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'

    private fun invisibleOnly(text: String, from: Int, to: Int): Boolean {
        var i = from
        while (i < to) {
            val cp = text.codePointAt(i)
            if (!isInvisible(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }

    /** Characters that show nothing and do nothing on their own (no direction marks, no blanks that take room). */
    private fun isInvisible(cp: Int): Boolean =
        cp == 0x00AD || cp == 0x034F || cp == 0x180E || cp in 0x200B..0x200D || cp in 0x2060..0x2064 ||
            cp == 0xFEFF || cp in 0xFE00..0xFE0F || cp in 0xE0000..0xE007F || cp in 0xE0100..0xE01EF
}

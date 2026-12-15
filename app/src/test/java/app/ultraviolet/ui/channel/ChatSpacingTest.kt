package app.ultraviolet.ui.channel

import app.ultraviolet.twitch.chat.Fragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChatSpacingTest {
    private fun text(s: String) = ChatSpacing.forDisplay(listOf(Fragment.Text(s))).single().text

    @Test
    fun `double spaces and invisible filler words leave one space`() {
        assertEquals("Follow us on our socials!", text("Follow us on our  socials!"))
        assertEquals("our socials", text("our ͏ socials"))
        assertEquals("our socials", text("our ​​ socials"))
        // Chatterino's duplicate-message bypass: a space and U+E0000 at the end.
        assertEquals("hello ", text("hello 󠀀"))
        assertEquals("hi", text("  hi"))
        assertEquals("a b", text("a\t \tb"))
    }

    @Test
    fun `emoji, text art and other spaces are kept`() {
        val family = "a 👨‍👩‍👧 b"
        assertEquals(family, text(family))
        assertEquals("love ❤️", text("love ❤️"))
        val england = "🏴󠁧󠁢󠁥󠁮󠁧󠁿"
        assertEquals("go $england", text("go $england"))
        // Invisible characters inside a word stay (they show nothing there anyway).
        assertEquals("f​ollow", text("f​ollow"))
        assertEquals("⠀⠀ ⠀", text("⠀⠀ ⠀"))
        assertEquals("a  b", text("a  b"))
        assertEquals("ㅤ x", text("ㅤ x"))
        // A direction mark on its own could reorder what follows: left alone.
        assertEquals("a ‮ b", text("a ‮ b"))
    }

    @Test
    fun `spaces are counted across pieces`() {
        val kappa = Fragment.Emote("Kappa", "25", animated = false)
        val out = ChatSpacing.forDisplay(listOf(Fragment.Text("hi  "), kappa, Fragment.Text("  there"), Fragment.Text("  !")))
        assertEquals(listOf("hi ", "Kappa", " there", " !"), out.map { it.text })
        assertSame(kappa, out[1])
        // After a piece that ends in a space, the next one's leading spaces go (emptied, not removed).
        val run = ChatSpacing.forDisplay(listOf(Fragment.Text("a "), Fragment.Text(" "), kappa))
        assertEquals(listOf("a ", "", "Kappa"), run.map { it.text })
    }

    @Test
    fun `the space between an emote and a zero-width one stays`() {
        val a = Fragment.Emote("A", "1", animated = false)
        val b = Fragment.Emote("B", "2", animated = false)
        val pieces = listOf(a, Fragment.Text(" "), b)
        assertSame(pieces, ChatSpacing.forDisplay(pieces))
    }

    @Test
    fun `nothing to change gives the same list`() {
        val pieces = listOf(Fragment.Text("all fine here"), Fragment.Mention("@x", "1", "x"), Fragment.Text(" ok"))
        assertSame(pieces, ChatSpacing.forDisplay(pieces))
    }
}

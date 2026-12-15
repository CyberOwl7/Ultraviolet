package app.ultraviolet.twitch

import app.ultraviolet.twitch.moderation.ChatCommand
import app.ultraviolet.twitch.moderation.ChatCommands
import app.ultraviolet.twitch.moderation.CommandParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelRoleCommandsTest {
    private fun ok(text: String) = (ChatCommands.parse(text) as CommandParse.Ok).command

    @Test fun `raid and unraid`() {
        assertEquals(ChatCommand.Raid("someone"), ok("/raid @SomeOne"))
        assertEquals(ChatCommand.Unraid, ok("/unraid"))
        assertTrue(ChatCommands.parse("/raid") is CommandParse.Usage)
    }

    @Test fun `vip and mod, given and taken`() {
        assertEquals(ChatCommand.Vip("a_b", add = true), ok("/vip a_b"))
        assertEquals(ChatCommand.Vip("a_b", add = false), ok("/unvip a_b"))
        assertEquals(ChatCommand.Mod("x", add = true), ok("/mod x"))
        assertEquals(ChatCommand.Mod("x", add = false), ok("/unmod @x"))
        assertTrue(ChatCommands.parse("/mod") is CommandParse.Usage)
    }
}

package app.ultraviolet.ui.mod

import app.ultraviolet.R
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.moderation.ChatCommand
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ModQuestionsTest {
    @Test fun `every command that acts on someone or on chat asks`() {
        val risky = listOf(
            ChatCommand.Ban("bob", null), ChatCommand.Timeout("bob", 600, null), ChatCommand.Unban("bob"), ChatCommand.Warn("bob", "spam"),
            ChatCommand.Suspect("bob", Suspicion.Restricted), ChatCommand.Suspect("bob", null), ChatCommand.Slow(30), ChatCommand.Slow(null),
            ChatCommand.Followers(10), ChatCommand.Followers(0), ChatCommand.Followers(null), ChatCommand.Subscribers(true), ChatCommand.EmoteOnly(true),
            ChatCommand.UniqueChat(false), ChatCommand.Shield(true), ChatCommand.Shield(false), ChatCommand.Clear, ChatCommand.Raid("ann"),
            ChatCommand.Vip("bob", true), ChatCommand.Mod("bob", false),
        )
        val questions = risky.map { ModQuestions.of(it, "Mia") }
        questions.forEach { assertNotNull(it) }
        assertEquals(risky.size, questions.map { it!!.title }.distinct().size + 1) // following for any time or a while: the same title
        assertNull(ModQuestions.of(ChatCommand.Unraid, "Mia"))
    }

    @Test fun `the button says what will happen`() {
        assertEquals(R.string.mod_turn_on, ModQuestions.shield(true, "Mia").confirm)
        assertEquals(R.string.mod_turn_off, ModQuestions.shield(false, "Mia").confirm)
        assertEquals(ModText.Res(R.string.mod_ask_timeout, listOf("bob", ModText.Duration(600))), ModQuestions.timeout("bob", 600).title)
    }

    @Test fun `a command waits for the answer`() = runTest {
        val questions = CommandQuestions()
        val yes = async { questions.ask(ModQuestions.clear("Mia")) }
        runCurrent()
        assertFalse(yes.isCompleted)
        questions.open.value!!.answer(true)
        questions.open.value?.answer(false) // the dialog closing after the yes
        assertTrue(yes.await())
        assertNull(questions.open.value)

        val no = async { questions.ask(ModQuestions.clear("Mia")) }
        runCurrent()
        questions.open.value!!.answer(false)
        assertFalse(no.await())
    }

    @Test fun `another command calls the first one off, and one that is gone leaves no question`() = runTest {
        val questions = CommandQuestions()
        val first = async { questions.ask(ModQuestions.clear("Mia")) }
        runCurrent()
        val second = async { questions.ask(ModQuestions.unpin()) }
        runCurrent()
        assertFalse(first.await())
        assertEquals(ModQuestions.unpin(), questions.open.value!!.question)
        second.cancel()
        runCurrent()
        assertNull(questions.open.value)
    }
}

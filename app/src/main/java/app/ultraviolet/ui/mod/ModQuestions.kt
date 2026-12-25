package app.ultraviolet.ui.mod

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.moderation.ChatCommand
import app.ultraviolet.twitch.moderation.Lockdown
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

// What the app asks before it moderates. Rule: a button, chip, swipe, menu entry or chat command that acts on a person, a
// message or the whole channel never does so by itself; it asks one of these first. Only undoing what was just done
// (a snackbar's Undo) and stopping something (a raid's countdown) go without.

/** A question before something is done: [confirm] is the button that does it. */
data class ModQuestion(val title: ModText, val text: ModText, @StringRes val confirm: Int)

/** The chat modes that are only on or off. */
enum class ToggleMode { Subscribers, Emotes, Unique }

object ModQuestions {
    private fun res(@StringRes id: Int, vararg args: Any) = ModText.Res(id, args.toList())

    fun shield(on: Boolean, channel: String) =
        if (on) ModQuestion(res(R.string.mod_ask_shield_on, channel), res(R.string.mod_ask_shield_on_text), R.string.mod_turn_on)
        else ModQuestion(res(R.string.mod_ask_shield_off, channel), res(R.string.mod_ask_shield_off_text), R.string.mod_turn_off)

    fun mode(mode: ToggleMode, on: Boolean, channel: String): ModQuestion {
        val (title, text) = when (mode) {
            ToggleMode.Subscribers -> if (on) R.string.mod_ask_subs_on to R.string.mod_ask_subs_on_text else R.string.mod_ask_subs_off to R.string.mod_ask_subs_off_text
            ToggleMode.Emotes -> if (on) R.string.mod_ask_emotes_on to R.string.mod_ask_emotes_on_text else R.string.mod_ask_emotes_off to R.string.mod_ask_emotes_off_text
            ToggleMode.Unique -> if (on) R.string.mod_ask_unique_on to R.string.mod_ask_unique_on_text else R.string.mod_ask_unique_off to R.string.mod_ask_unique_off_text
        }
        return ModQuestion(res(title, channel), res(text), if (on) R.string.mod_turn_on else R.string.mod_turn_off)
    }

    /** [seconds] null: off. */
    fun slow(seconds: Int?, channel: String) =
        if (seconds != null) ModQuestion(res(R.string.mod_ask_slow_on, channel), res(R.string.mod_ask_slow_on_text, ModText.Duration(seconds)), R.string.mod_turn_on)
        else ModQuestion(res(R.string.mod_ask_slow_off, channel), res(R.string.mod_ask_slow_off_text), R.string.mod_turn_off)

    /** [minutes] null: off; 0: any follower. */
    fun followers(minutes: Int?, channel: String) = when (minutes) {
        null -> ModQuestion(res(R.string.mod_ask_followers_off, channel), res(R.string.mod_ask_followers_off_text), R.string.mod_turn_off)
        0 -> ModQuestion(res(R.string.mod_ask_followers_on, channel), res(R.string.mod_ask_followers_any_text), R.string.mod_turn_on)
        else -> ModQuestion(res(R.string.mod_ask_followers_on, channel), res(R.string.mod_ask_followers_on_text, ModText.Duration(minutes * 60)), R.string.mod_turn_on)
    }

    fun lockdown(on: Boolean, channel: String) =
        if (on) ModQuestion(res(R.string.mod_ask_lockdown, channel), res(R.string.mod_ask_lockdown_text, ModText.Duration(Lockdown.FOLLOW_MINUTES * 60)), R.string.mod_lockdown)
        else ModQuestion(res(R.string.mod_ask_lift, channel), res(R.string.mod_ask_lift_text), R.string.mod_lift_lockdown)

    fun clear(channel: String) = ModQuestion(res(R.string.mod_ask_clear, channel), res(R.string.mod_ask_clear_text), R.string.mod_clear_chat)

    fun delete(m: ChatMessage) = ModQuestion(res(R.string.mod_ask_delete), res(R.string.mod_ask_delete_text, m.displayName, m.text), R.string.delete)

    fun timeout(name: String, seconds: Int) =
        ModQuestion(res(R.string.mod_ask_timeout, name, ModText.Duration(seconds)), res(R.string.mod_ask_timeout_text), R.string.mod_timeout)

    fun ban(name: String) = ModQuestion(res(R.string.mod_ban_confirm_title, name), res(R.string.mod_ban_confirm_text), R.string.mod_ban)

    fun unban(name: String) = ModQuestion(res(R.string.mod_unban_request_approve_title, name), res(R.string.mod_ask_unban_text), R.string.mod_unban)

    fun unpin() = ModQuestion(res(R.string.mod_ask_unpin), res(R.string.mod_ask_unpin_text), R.string.mod_unpin)

    /** [to] null: the mark is taken off. */
    fun suspicion(name: String, to: Suspicion?) = when (to) {
        Suspicion.Monitored -> ModQuestion(res(R.string.mod_ask_monitor, name), res(R.string.mod_suspicion_monitor_summary), R.string.mod_suspicion_monitor)
        Suspicion.Restricted -> ModQuestion(res(R.string.mod_ask_restrict, name), res(R.string.mod_suspicion_restrict_summary), R.string.mod_suspicion_restrict)
        null -> ModQuestion(res(R.string.mod_ask_unmark, name), res(R.string.mod_suspicion_none_summary), R.string.mod_suspicion_none)
    }

    fun vip(name: String, add: Boolean) =
        if (add) ModQuestion(res(R.string.mod_ask_vip_add, name), res(R.string.mod_ask_vip_add_text), R.string.mod_make_vip)
        else ModQuestion(res(R.string.mod_ask_vip_remove, name), res(R.string.mod_ask_vip_remove_text), R.string.mod_vip_remove)

    fun moderator(name: String, add: Boolean) =
        if (add) ModQuestion(res(R.string.mod_ask_mod_add, name), res(R.string.mod_ask_mod_add_text), R.string.mod_make_mod)
        else ModQuestion(res(R.string.mod_ask_mod_remove, name), res(R.string.mod_ask_mod_remove_text), R.string.mod_mod_remove)

    fun blockTerm(term: String, add: Boolean) =
        if (add) ModQuestion(res(R.string.mod_ask_term_add, term), res(R.string.mod_ask_term_add_text), R.string.mod_block_term)
        else ModQuestion(res(R.string.mod_ask_term_remove, term), res(R.string.mod_ask_term_remove_text), R.string.mod_unblock_term)

    /** Before a command typed into [channel]'s chat; null for the two that harm nobody: an announcement and stopping a raid. */
    fun of(c: ChatCommand, channel: String): ModQuestion? = when (c) {
        is ChatCommand.Ban -> ban(c.login)
        is ChatCommand.Timeout -> timeout(c.login, c.seconds)
        is ChatCommand.Unban -> unban(c.login)
        is ChatCommand.Warn -> ModQuestion(res(R.string.mod_ask_warn, c.login), res(R.string.mod_warn_text), R.string.mod_warn)
        is ChatCommand.Suspect -> suspicion(c.login, c.suspicion)
        is ChatCommand.Slow -> slow(c.seconds, channel)
        is ChatCommand.Followers -> followers(c.minutes, channel)
        is ChatCommand.Subscribers -> mode(ToggleMode.Subscribers, c.on, channel)
        is ChatCommand.EmoteOnly -> mode(ToggleMode.Emotes, c.on, channel)
        is ChatCommand.UniqueChat -> mode(ToggleMode.Unique, c.on, channel)
        is ChatCommand.Shield -> shield(c.on, channel)
        ChatCommand.Clear -> clear(channel)
        is ChatCommand.Raid -> ModQuestion(res(R.string.raid_confirm_title, c.login), res(R.string.raid_confirm_text, c.login), R.string.mod_raid)
        is ChatCommand.Vip -> vip(c.login, c.add)
        is ChatCommand.Mod -> moderator(c.login, c.add)
        is ChatCommand.Announce, ChatCommand.Unraid -> null
    }
}

/** Asks [question]; [onConfirm] gets the reason typed, where there is a field for one ([withReason]); [onDismiss] follows either answer. */
@Composable
fun ModQuestionDialog(question: ModQuestion, onDismiss: () -> Unit, withReason: Boolean = false, onConfirm: (reason: String?) -> Unit) {
    val context = LocalContext.current
    var reason by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(question.title.resolve(context)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(question.text.resolve(context))
                if (withReason) OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(500) },
                    label = { Text(stringResource(R.string.mod_reason_optional)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(reason.trim().ifBlank { null }); onDismiss() }) {
                Text(stringResource(question.confirm), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A [question] with what a yes does ([run], given the reason typed when there is a field for one). */
class ModAsk(val question: ModQuestion, val withReason: Boolean = false, val run: (reason: String?) -> Unit)

/** Asks [ask], when there is one. */
@Composable
fun ModAskDialog(ask: ModAsk?, onDismiss: () -> Unit) {
    // By its own identity: a new question never starts with the reason typed for the last one.
    if (ask != null) key(ask) { ModQuestionDialog(ask.question, onDismiss, ask.withReason, ask.run) }
}

/** The question before a chat command, asked while the chat box waits for the answer (ChatCommandRouter.run). */
class CommandQuestions {
    class Asked(val question: ModQuestion) {
        internal val answer = CompletableDeferred<Boolean>()

        /** Only the first answer counts. */
        fun answer(yes: Boolean) {
            answer.complete(yes)
        }
    }

    private val _open = MutableStateFlow<Asked?>(null)
    val open: StateFlow<Asked?> = _open.asStateFlow()

    /** True once the user confirmed; false when they didn't, or another command came in between. */
    suspend fun ask(question: ModQuestion): Boolean {
        val mine = Asked(question)
        _open.getAndUpdate { mine }?.answer(false)
        try {
            return mine.answer.await()
        } finally {
            // Also when the chat box went away while waiting: no question is left behind that does nothing.
            _open.compareAndSet(mine, null)
        }
    }
}

@Composable
fun CommandQuestionDialog(questions: CommandQuestions) {
    val asked = questions.open.collectAsStateWithLifecycle().value ?: return
    ModQuestionDialog(asked.question, onDismiss = { asked.answer(false) }) { asked.answer(true) }
}

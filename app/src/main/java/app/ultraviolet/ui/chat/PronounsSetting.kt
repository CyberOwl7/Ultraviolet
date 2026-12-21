package app.ultraviolet.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.chat.rememberPronouns
import app.ultraviolet.ui.settings.SwitchRow
import kotlinx.coroutines.launch

/** Settings › Chat: pronouns on user cards, and optionally before names in chat. */
@Composable
fun PronounsSetting() {
    val pronouns = rememberPronouns()
    val on by pronouns.enabled.collectAsStateWithLifecycle()
    val inChat by pronouns.inChat.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    SwitchRow(stringResource(R.string.pronouns_setting), stringResource(R.string.pronouns_setting_summary), on) {
        scope.launch { pronouns.setEnabled(it) }
    }
    if (on) {
        SwitchRow(stringResource(R.string.pronouns_in_chat), stringResource(R.string.pronouns_in_chat_summary), inChat) {
            scope.launch { pronouns.setInChat(it) }
        }
    }
}

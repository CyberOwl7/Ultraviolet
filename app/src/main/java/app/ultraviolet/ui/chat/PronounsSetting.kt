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

/** Settings › Chat: pronouns before names and on user cards. */
@Composable
fun PronounsSetting() {
    val pronouns = rememberPronouns()
    val on by pronouns.enabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    SwitchRow(stringResource(R.string.pronouns_setting), stringResource(R.string.pronouns_setting_summary), on) {
        scope.launch { pronouns.setEnabled(it) }
    }
}

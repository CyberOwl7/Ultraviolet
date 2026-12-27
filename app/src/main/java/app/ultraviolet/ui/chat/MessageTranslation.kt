package app.ultraviolet.ui.chat

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.translate.ChatTranslator
import app.ultraviolet.translate.LanguageList
import app.ultraviolet.translate.Languages
import app.ultraviolet.translate.Translation
import app.ultraviolet.translate.rememberChatTranslator
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.ui.channel.LABEL_SIZE
import app.ultraviolet.ui.channel.LINE_HEIGHT
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.rememberCopy
import app.ultraviolet.ui.settings.Label
import app.ultraviolet.ui.settings.PickRow
import app.ultraviolet.ui.settings.RemovableChips
import app.ultraviolet.ui.settings.SwitchRow
import kotlinx.coroutines.launch

/** *Translate* in a message's long-press menu, or *Hide translation* once there is one; nothing for a message without words. */
@Composable
fun TranslateEntry(m: ChatMessage, stream: String?, onDismiss: () -> Unit) {
    val translator = rememberChatTranslator()
    val context = LocalContext.current
    if (translator.of(m.id) != null) {
        MenuEntry(R.string.translate_hide, Icons.Default.VisibilityOff) { onDismiss(); translator.hide(m.id) }
    } else if (remember(m) { Languages.wordsOf(m).isNotEmpty() }) {
        MenuEntry(R.string.translate_message, Icons.Default.Translate) {
            onDismiss()
            if (translator.inChat) translator.translate(m, stream) else TranslateText.open(context, m.text)
        }
    }
}

/** What *Translate* gave for [m], under it: tap for more (another language, copy, hide). Nothing while it wasn't asked for. */
@Composable
fun MessageTranslation(m: ChatMessage, stream: String?, fontSize: TextUnit) {
    val translator = rememberChatTranslator()
    val now = translator.of(m.id) ?: return
    MessageTranslation(m, now, stream, fontSize, translator)
}

@Composable
private fun MessageTranslation(m: ChatMessage, now: Translation, stream: String?, fontSize: TextUnit, translator: ChatTranslator) {
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { menu = true }.padding(vertical = 2.dp)) {
            val icon = with(LocalDensity.current) { (fontSize * LINE_HEIGHT).toDp() }
            Icon(Icons.Default.Translate, null, Modifier.padding(end = 6.dp).size(icon).padding(2.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                if (now is Translation.Done) {
                    val from = stringResource(R.string.translate_from, languageName(now.from))
                    Text(
                        buildAnnotatedString {
                            append(now.text)
                            withStyle(SpanStyle(color = quiet, fontSize = fontSize * LABEL_SIZE)) { append("  $from") }
                        },
                        fontSize = fontSize,
                        lineHeight = fontSize * LINE_HEIGHT,
                    )
                } else {
                    Text(noteOf(now, m.id, translator), fontSize = fontSize * LABEL_SIZE, lineHeight = fontSize * LINE_HEIGHT, color = quiet)
                }
                when (now) {
                    is Translation.Needs ->
                        LineAction(stringResource(R.string.translate_download, Formatter.formatShortFileSize(LocalContext.current, now.bytes))) { translator.download(m.id) }
                    is Translation.Failed -> LineAction(stringResource(R.string.try_again)) { translator.translate(m, stream) }
                    is Translation.Unknown, is Translation.Same -> LineAction(stringResource(R.string.translate_pick)) { picking = true }
                    else -> Unit
                }
            }
        }
        AppDropdownMenu(menu, onDismissRequest = { menu = false }) {
            val copy = rememberCopy()
            val context = LocalContext.current
            if (now is Translation.Done) MenuEntry(R.string.translate_copy, Icons.Default.ContentCopy) { menu = false; copy(m.displayName, now.text) }
            MenuEntry(R.string.translate_other, Icons.Default.Language) { menu = false; picking = true }
            MenuEntry(R.string.translate_other_app, Icons.AutoMirrored.Filled.OpenInNew) { menu = false; TranslateText.open(context, m.text) }
            MenuEntry(R.string.translate_hide, Icons.Default.VisibilityOff) { menu = false; translator.hide(m.id) }
        }
    }
    if (picking) LanguageDialog(translator, onDismiss = { picking = false }) { translator.translate(m, stream, from = it) }
}

/** A button in line with the text over it. */
@Composable
private fun LineAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clickable(role = Role.Button, onClick = onClick).padding(top = 8.dp, bottom = 12.dp, end = 24.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun noteOf(now: Translation, id: String, translator: ChatTranslator): String = when (now) {
    is Translation.Needs -> stringResource(R.string.translate_needs, languageName(now.from))
    is Translation.Downloading -> stringResource(R.string.translate_downloading, languageName(now.from), (translator.progress(id) * 100).toInt())
    is Translation.Same -> stringResource(R.string.translate_same, languageName(now.language))
    is Translation.Unknown -> stringResource(R.string.translate_unknown)
    is Translation.Failed -> stringResource(if (now.download) R.string.translate_download_failed else R.string.translate_failed)
    is Translation.Working, is Translation.Done -> stringResource(R.string.translate_working)
}

@Composable
private fun languageName(language: String): String = remember(language) { Languages.nameOf(language) }

/** Asks which language a message is in. */
@Composable
private fun LanguageDialog(translator: ChatTranslator, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val languages by rememberLanguages(translator)
    val sources = remember(languages) { languages?.sources.orEmpty().map { it to Languages.nameOf(it) }.sortedBy { it.second.lowercase() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.translate_pick)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(sources, key = { it.first }) { (language, name) ->
                    Text(
                        name,
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onDismiss(); onPick(language) }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun rememberLanguages(translator: ChatTranslator) = produceState<LanguageList?>(null, translator) { value = translator.languages() }

/** Settings › Chat: whether translations show in chat, in which language, and the languages on the phone. */
@Composable
fun TranslateSettings() {
    val translator = rememberChatTranslator()
    val scope = rememberCoroutineScope()
    SwitchRow(stringResource(R.string.translate_in_chat), stringResource(R.string.translate_in_chat_summary), translator.inChat) {
        scope.launch { translator.setInChat(it) }
    }
    if (!translator.inChat) return

    val languages by rememberLanguages(translator)
    val app = stringResource(R.string.translate_to_app, languageName(translator.appLanguage()))
    val targets = remember(languages, app) {
        listOf<Pair<String?, String>>(null to app) + languages?.targets.orEmpty().map { it to Languages.nameOf(it) }.sortedBy { it.second.lowercase() }
    }
    PickRow(stringResource(R.string.translate_to), stringResource(R.string.translate_to_summary), translator.chosenTarget, targets) {
        scope.launch { translator.setTarget(it) }
    }

    var changes by remember { mutableStateOf(0) }
    val pairs by produceState(emptyMap<String, Long>(), translator, changes) { value = translator.downloaded() }
    if (pairs.isEmpty()) return
    val context = LocalContext.current
    Label(stringResource(R.string.translate_downloaded), stringResource(R.string.translate_downloaded_summary))
    val named = pairs.entries.sortedBy { it.key }.map { (pair, bytes) ->
        val (from, to) = pair.split('-')
        pair to stringResource(R.string.translate_pair, languageName(from), languageName(to), Formatter.formatShortFileSize(context, bytes))
    }
    RemovableChips(named, { it.second }, R.string.translate_remove) { (pair, _) ->
        scope.launch { translator.remove(pair); changes++ }
    }
}

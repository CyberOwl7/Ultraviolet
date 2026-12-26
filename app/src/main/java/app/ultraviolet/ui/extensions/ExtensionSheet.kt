package app.ultraviolet.ui.extensions

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.extensions.ExtensionQuestion
import app.ultraviolet.extensions.ExtensionSession
import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.twitch.extensions.ExtensionAsk
import app.ultraviolet.twitch.publicapi.BitsResult
import app.ultraviolet.ui.chat.bitsRefusalText
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.events.Picture
import app.ultraviolet.ui.part.exact
import kotlinx.coroutines.delay

/**
 * An open extension in a sheet over the chat; the stream goes on above it. Dragging the page scrolls the extension, so the
 * sheet closes by its handle, its × or back. What the extension wants of the viewer comes as a question of the app's.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionSheet(
    session: ExtensionSession,
    all: List<ChannelExtension>,
    login: String,
    game: String?,
    live: Boolean,
    onOther: (ChannelExtension) -> Unit,
    onSubscribe: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false,
        dragHandle = null,
        // The video stays bright.
        scrimColor = Color.Black.copy(alpha = 0.2f),
    ) {
        // How often it was loaded: another number makes its page anew.
        var load by remember(session) { mutableIntStateOf(0) }
        Column(Modifier.fillMaxWidth().fillMaxHeight(SHEET_FRACTION).imePadding().navigationBarsPadding()) {
            ExtensionBar(session.extension, all, onOther, onReload = { load++ }, onDismiss)
            if (extensionsSupported()) {
                key(session, load) { ExtensionBody(session, game, live, onTwitch(login, session.extension)) }
            } else {
                Problem(stringResource(R.string.ext_unsupported), onTwitch(login, session.extension))
            }
        }
    }
    val subscribe by rememberUpdatedState(onSubscribe)
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(session) { session.wishes.collect { if (it == ExtensionAsk.Subscribe) subscribe?.invoke() else dismiss() } }
    Refusals(session)
    val question by session.question.collectAsStateWithLifecycle()
    question?.let { q -> ExtensionQuestionDialog(q, session.extension.name) { yes -> session.answer(q, yes) } }
}

/** The most of the screen it takes: the video (16:9 in portrait) stays free. */
private const val SHEET_FRACTION = 0.68f

@Composable
internal fun ExtensionBar(extension: ChannelExtension, all: List<ChannelExtension>, onOther: (ChannelExtension) -> Unit, onReload: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Picture(extension.iconUrl, Icons.Default.Extension, MaterialTheme.colorScheme.primary, 28.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(extension.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (extension.author.isNotBlank()) {
                Text(stringResource(R.string.ext_by, extension.author), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val others = all.filter { it.clientId != extension.clientId }
        if (others.isNotEmpty()) {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.Extension, stringResource(R.string.ext_other)) }
                AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    others.forEach { e ->
                        AppMenuItem(
                            text = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Picture(e.iconUrl, Icons.Default.Extension, MaterialTheme.colorScheme.primary, 24.dp) },
                            onClick = { menu = false; onOther(e) },
                        )
                    }
                }
            }
        }
        IconButton(onClick = onReload) { Icon(Icons.Default.Refresh, stringResource(R.string.login_page_reload)) }
        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
    }
}

@Composable
private fun ExtensionBody(session: ExtensionSession, game: String?, live: Boolean, onTwitch: () -> Unit) {
    val phase by session.phase.collectAsStateWithLifecycle()
    var silent by remember { mutableStateOf(false) }
    LaunchedEffect(phase) {
        silent = false
        if (phase == ExtensionSession.Phase.Starting) {
            delay(SILENT_MS)
            silent = true
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value.toInt()
        val height = maxHeight.value.toInt()
        LaunchedEffect(session, game, live, width, height) { session.surroundings(ExtensionSession.Surroundings(game, live, width, height)) }
        ExtensionPage(session, Modifier.fillMaxSize())
        when {
            silent -> Problem(stringResource(R.string.ext_silent), onTwitch)
            phase == ExtensionSession.Phase.Starting -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Text(stringResource(R.string.ext_starting, session.extension.name), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

private const val SILENT_MS = 15_000L

@Composable
private fun Problem(text: String, onTwitch: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        OutlinedButton(onClick = onTwitch, modifier = Modifier.padding(top = 12.dp)) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp))
            Text(stringResource(R.string.ext_on_twitch), Modifier.padding(start = 8.dp))
        }
    }
}

/** The extension on Twitch's website, in the browser: a panel in a window of its own, others with the stream they lie over. */
@Composable
private fun onTwitch(login: String, extension: ChannelExtension): () -> Unit {
    val context = LocalContext.current
    val url = if (extension.place == ChannelExtension.Place.Panel) "https://www.twitch.tv/popout/$login/extensions/${extension.clientId}/panel" else twitchChannelUrl(login)
    return { Browser.openOrTell(context, url) }
}

/** Notes on what Twitch refused. */
@Composable
private fun Refusals(session: ExtensionSession) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var last by remember(session) { mutableStateOf<BitsResult?>(null) }
    LaunchedEffect(session) { session.refusals.collect { last = it } }
    val text = when (val r = last) {
        null, is BitsResult.Sent -> null
        is BitsResult.Refused -> if (r.code == ExtensionSession.NO_LOGIN) resources.getString(R.string.ext_need_login) else stringResource(R.string.ext_refused, bitsRefusalText(r.code))
        BitsResult.IntegrityRequired, is BitsResult.Failed -> resources.getString(R.string.ext_failed)
    }
    LaunchedEffect(text) {
        if (text != null) {
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            last = null
        }
    }
}

/** Asks what only the viewer can decide; nothing happens at Twitch before [answer] says yes. */
@Composable
internal fun ExtensionQuestionDialog(q: ExtensionQuestion, extension: String, answer: (Boolean) -> Unit) {
    val (title, text, button) = when (q) {
        is ExtensionQuestion.Follow -> Triple(stringResource(R.string.ext_follow_title, q.login), stringResource(R.string.ext_follow_text, extension), stringResource(R.string.nav_follow))
        is ExtensionQuestion.UseBits -> {
            val bits = exact(q.offer.bits)
            Triple(
                stringResource(R.string.ext_bits_title, bits),
                listOfNotNull(stringResource(R.string.ext_bits_text, extension, bits, q.product.name), q.offer.balance?.let { stringResource(R.string.ext_bits_balance, exact(it)) }).joinToString("\n\n"),
                stringResource(R.string.ext_bits_button, bits),
            )
        }
        ExtensionQuestion.ShareIdentity -> Triple(stringResource(R.string.ext_share_title), stringResource(R.string.ext_share_text, extension), stringResource(R.string.ext_share_button))
    }
    // Not ConfirmDialog: that closes before it confirms, and closing is a no here.
    AlertDialog(
        onDismissRequest = { answer(false) },
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { answer(true) }) { Text(button) } },
        dismissButton = { TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.cancel)) } },
    )
}

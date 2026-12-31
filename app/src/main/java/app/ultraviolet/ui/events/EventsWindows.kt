package app.ultraviolet.ui.events

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.extensions.ChannelExtension
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.extensions.ExtensionSheet
import app.ultraviolet.ui.theme.isDark
import app.ultraviolet.websession.WebSessionPurpose

/** The "What's on" window and the open extension, when there is one. [onPage], [onBits]: see [EventsActions]. */
@Composable
fun EventsWindows(game: String?, live: Boolean, onPage: ((WebSessionPurpose) -> Unit)?, onBits: (() -> Unit)?, room: EventsRoom = hiltViewModel<EventsViewModel>().room) {
    val sheet by room.sheet.collectAsStateWithLifecycle()
    val open by room.open.collectAsStateWithLifecycle()
    val language = stringResource(R.string.language_tag)
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val dark = MaterialTheme.colorScheme.isDark
    if (sheet == null && open == null) return
    val ui by room.ui.collectAsStateWithLifecycle()
    val openExtension = { e: ChannelExtension -> room.openExtension(e, language, locale, dark) }
    sheet?.let {
        EventsSheet(ui, it.item, EventsActions(onPage, onBits, onExtension = openExtension, onDismiss = room::closeSheet))
    }
    open?.let { session ->
        ExtensionSheet(
            session, ui.extensions, ui.login, game, live,
            onOther = openExtension,
            onSubscribe = onPage?.let { { room.closeExtension(); it(WebSessionPurpose.Subscribe) } },
            onDismiss = room::closeExtension,
        )
    }
}

/** The channel menu's way to the window, for when its strip was closed or has nothing in it. */
@Composable
fun EventsMenuItem(onDone: () -> Unit, room: EventsRoom = hiltViewModel<EventsViewModel>().room) = MenuEntry(R.string.events_title, Icons.Default.Campaign) {
    onDone()
    room.openSheet()
}

package app.ultraviolet.widget

import android.content.Context
import android.os.PersistableBundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.di.AppScope
import app.ultraviolet.language.AppLanguage
import app.ultraviolet.notify.appLinkIntent
import app.ultraviolet.playback.NowPlaying
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Long-press shortcuts on the app's launcher icon: the channels watched last ("Watch <name>"), newest first. Each
 * stream that starts is pushed as a dynamic shortcut (Android keeps the few most recent and ranks them), opening
 * the channel through its twitch.tv link like a notification does. Logging out leaves them (channels aren't secret).
 */
@Singleton
class ChannelShortcuts @Inject constructor(
    @ApplicationContext private val context: Context,
    nowPlaying: NowPlaying,
    @AppScope scope: CoroutineScope,
) {
    init {
        scope.launch {
            nowPlaying.channel.filterNotNull().distinctUntilChangedBy { it.login }.collect { c ->
                runCatching { push(c.login, c.displayName) }
            }
        }
        // Android keeps the texts as they were when a shortcut was made.
        scope.launch {
            AppLanguage.changes.drop(1).collect { runCatching { rename() } }
        }
    }

    private fun rename() {
        val renamed = ShortcutManagerCompat.getDynamicShortcuts(context).mapNotNull { s ->
            val login = s.id.removePrefix(ID).takeIf { it != s.id } ?: return@mapNotNull null
            shortcut(login, s.extras?.getString(NAME) ?: return@mapNotNull null)
        }
        ShortcutManagerCompat.updateShortcuts(context, renamed)
    }

    private fun push(login: String, name: String) {
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut(login, name))
    }

    private fun shortcut(login: String, name: String): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, ID + login)
            .setShortLabel(name.take(SHORT_LABEL))
            .setLongLabel(context.getString(R.string.shortcut_watch, name))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(appLinkIntent(context, twitchChannelUrl(login)))
            .setExtras(PersistableBundle().apply { putString(NAME, name) })
            .build()

    private companion object {
        const val SHORT_LABEL = 10
        const val ID = "channel:"
        /** The channel's whole name, for [rename]. */
        const val NAME = "name"
    }
}

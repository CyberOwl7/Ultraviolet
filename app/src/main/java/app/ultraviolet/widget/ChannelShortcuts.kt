package app.ultraviolet.widget

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NowPlaying
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChangedBy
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
    }

    private fun push(login: String, name: String) {
        val intent = Intent(Intent.ACTION_VIEW, twitchChannelUrl(login).toUri(), context, MainActivity::class.java)
        val shortcut = ShortcutInfoCompat.Builder(context, "channel:$login")
            .setShortLabel(name.take(SHORT_LABEL))
            .setLongLabel(context.getString(R.string.shortcut_watch, name))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }

    private companion object {
        const val SHORT_LABEL = 10
    }
}

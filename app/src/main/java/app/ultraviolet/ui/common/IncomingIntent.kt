package app.ultraviolet.ui.common

import android.content.Intent
import androidx.core.net.toUri
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.notify.OpenMultiView
import app.ultraviolet.streaks.StreakWorker
import app.ultraviolet.update.UpdateWorker
import app.ultraviolet.whispers.Whispers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What the app takes from an intent it is started with. Every installed app may start MainActivity (that is how links
 * and the launcher work), and the navigation library reads more from an intent than its link: extras of its own that
 * name any screen with any arguments, such as Twitch's activation page, signed in, with someone else's login code
 * filled in. So the intent is built anew from what the app itself puts into one, and only a channel's link gets
 * through to the navigation.
 */
object IncomingIntent {
    /** [intent] with only its action, categories, flags and link, and the extras of the app's own notifications. */
    fun clean(intent: Intent): Intent {
        val out = Intent(intent.action).setFlags(intent.flags).setComponent(intent.component)
        intent.categories?.forEach { out.addCategory(it) }
        if (intent.action == Intent.ACTION_VIEW) out.setData(intent.data)
        // Extras another app made up can fail to unpack; nothing of the app's own is lost with them.
        runCatching {
            intent.getStringExtra(Whispers.EXTRA_USER_ID)?.let { out.putExtra(Whispers.EXTRA_USER_ID, it) }
            if (intent.getBooleanExtra(OpenMultiView.EXTRA, false)) out.putExtra(OpenMultiView.EXTRA, true)
            if (intent.getBooleanExtra(UpdateWorker.EXTRA_SHOW_UPDATE, false)) out.putExtra(UpdateWorker.EXTRA_SHOW_UPDATE, true)
        }
        return out
    }

    /** [intent] for the navigation: its link as a plain channel link, or without one when it isn't a channel's. */
    fun channelOnly(intent: Intent): Intent {
        val uri = intent.data ?: return intent
        return Intent(intent).setData(channelLink(uri.toString())?.toUri())
    }

    /**
     * The channel link [url] is, written the way the app writes them; null for anything else. The navigation takes
     * whatever stands after twitch.tv/ for a channel's name, line breaks and all. The one thing kept besides the name is
     * the streak reminder's "Lurk" ([StreakWorker.LURK_PARAM]).
     */
    fun channelLink(url: String): String? = ChatLinks.channelLogin(url)?.let { login ->
        val lurk = url.toHttpUrlOrNull()?.queryParameter(StreakWorker.LURK_PARAM) == "1"
        twitchChannelUrl(login) + if (lurk) "?${StreakWorker.LURK_PARAM}=1" else ""
    }
}

package app.ultraviolet.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.WebView
import androidx.core.content.FileProvider
import app.ultraviolet.BuildConfig
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.QuietHours
import app.ultraviolet.notify.QuietMode
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.ui.home.HomePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The debug report users can share: app and device, settings that aren't secret (on/off and choices, never tokens,
 * proxy addresses or account names), the latest playback stats, the last crash and the [DebugLog]. All of it goes
 * through [Redactor] once more before it leaves the app.
 */
@Singleton
class DebugReport @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsStore,
    private val playback: PlaybackSettings,
    private val notifications: NotificationPrefs,
    private val home: HomePrefs,
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val nowPlaying: NowPlaying,
    private val presence: app.ultraviolet.presence.PresenceController,
) {
    suspend fun build(): String {
        val sections = linkedMapOf<String, List<String>>()
        sections["App"] = listOf(
            "Ultraviolet ${BuildConfig.VERSION_NAME} (build ${BuildConfig.BUILD_ID}), code ${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE}",
            "Twitch client ID set: ${BuildConfig.TWITCH_CLIENT_ID.isNotBlank()}",
            "Report made ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())}",
        )
        sections["Device"] = listOf(
            "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), security patch ${Build.VERSION.SECURITY_PATCH}",
            "WebView: ${webViewVersion()}",
            "Locale: ${Locale.getDefault().toLanguageTag()}",
        )
        val state = session.state.value
        sections["Account"] = listOf(
            "State: " + when (state) {
                is SessionState.LoggedIn -> "logged in, ${state.missingScopes.size} permission(s) missing" +
                    state.missingScopes.takeIf { it.isNotEmpty() }?.joinToString(prefix = " (", postfix = ")").orEmpty()
                SessionState.Guest -> "guest"
                SessionState.LoggedOut -> "logged out"
                SessionState.Loading -> "loading"
            },
            "twitch.tv web login: ${if (webLogin.login.value != null) "yes" else "no"}",
        )
        val p = playback.prefs.first()
        val proxy = settings.proxy.first()
        val n = notifications.current()
        sections["Settings"] = listOf(
            "Block ads: ${settings.blockAds.first()}, keep playing during ads: ${settings.keepPlayingDuringAds.first()}, " +
                "restore muted sound: ${settings.restoreMutedSound.first()}, " +
                "support mode channels: ${settings.supportedChannels.first().size}",
            "Proxy: enabled ${proxy.enabled}, risk accepted ${proxy.riskAccepted}, address set ${proxy.template.isNotBlank()}",
            "Low latency ${p.lowLatency}, catch-up ${p.catchUpSpeed}x, stats ${p.showStats}, focus ${p.focus}, mini player ${p.miniPlayer}, lurk folds ${p.lurkCollapses}",
            "Emotes: ${settings.emoteProviders.first().joinToString { it.name }}",
            "Go-live notifications: ${settings.goLiveNotifications.first()}, every ${n.intervalMinutes} min, quiet hours ${n.quietMode}" +
                (if (n.quietMode != QuietMode.Off) " ${QuietHours.format(n.quietStart)}-${QuietHours.format(n.quietEnd)}" else "") + ", muted channels ${n.muted.size}",
            "Tab bar at the top: ${home.navBarAtTop.first()}",
        )
        sections["Playback"] = listOf(
            nowPlaying.channel.value?.let { "Playing a stream" } ?: "Nothing playing",
            nowPlaying.stats.value?.toString() ?: "No stats",
        )
        sections["Twitch presence"] = withContext(Dispatchers.Main) { presence.reportLines() }
        // Off the main thread (the debug screen asks from it): the crash file, and the patterns run over the whole text.
        withContext(Dispatchers.IO) { DebugLog.lastCrash(context) }?.let { sections["Last crash"] = it.lines() }
        return withContext(Dispatchers.Default) {
            sections["Log (oldest first)"] = DebugLog.entries().map { it.format() }
            Redactor.redact(format(sections))
        }
    }

    /** Writes [text] to a file in the app's cache and opens Android's share sheet for it. */
    suspend fun share(activityContext: Context, text: String) {
        val file = withContext(Dispatchers.IO) {
            File(context.cacheDir, "debug").apply { mkdirs() }.resolve("ultraviolet-debug.txt").also { it.writeText(text) }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.debugfiles", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Ultraviolet debug report")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        activityContext.startActivity(Intent.createChooser(send, "Share debug report"))
    }

    fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Ultraviolet debug report", text))
    }

    private fun webViewVersion(): String = runCatching {
        val pkg = WebView.getCurrentWebViewPackage() ?: return "none"
        "${pkg.packageName} ${pkg.versionName}"
    }.getOrElse { if (it is PackageManager.NameNotFoundException) "none" else "unknown" }

    companion object {
        /** "## Title" sections with their lines, plain text. */
        fun format(sections: Map<String, List<String>>): String = buildString {
            sections.forEach { (title, lines) ->
                appendLine("## $title")
                lines.forEach { appendLine(it) }
                appendLine()
            }
        }.trimEnd() + "\n"
    }
}

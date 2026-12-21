package app.ultraviolet.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.ultraviolet.BuildConfig
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.TokenCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Settings › Updates. [includeBetas] defaults to on when the installed version is itself a beta or rc. */
data class UpdatePrefs(
    val autoCheck: Boolean = true,
    val includeBetas: Boolean = false,
    val skipped: String? = null,
    val lastCheckMillis: Long = 0L,
    val hasToken: Boolean = false,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    /** [progress] 0..1, or null while the size is unknown. */
    data class Downloading(val update: AvailableUpdate, val progress: Float?) : UpdateState
    /** Handed to Android's installer: it asks the user to confirm, then replaces (and closes) the app. */
    data class Installing(val update: AvailableUpdate) : UpdateState
    data class Failed(val reason: UpdateFailure, val update: AvailableUpdate? = null) : UpdateState
}

enum class UpdateFailure {
    /** GitHub answered 404: no such repository for this request (a private one without a token with access). */
    NeedsToken,
    /** GitHub refused the token (401). */
    BadToken,
    /** Too many requests without a token (403/429). */
    RateLimited,
    Network,
    /** The downloaded APK's SHA-256 isn't the one GitHub lists for it. */
    Corrupt,
    /** Android's installer refused it (another signing key, too little space, …). */
    InstallFailed,
    /** The user turned down Android's confirmation. */
    Cancelled,
}

/**
 * In-app updates from the GitHub Releases that Obtainium also reads (the Release workflow publishes
 * `Ultraviolet-<version>.apk` to each): [check] finds a newer release ([UpdateCheck]), [install] downloads its APK,
 * checks it against GitHub's SHA-256, and hands it to Android's [PackageInstaller]. Android only accepts an APK
 * signed with the installed app's key, and asks the user to confirm unless it lets the app update itself silently
 * (Android 12+, see [installApk]).
 *
 * No account or token is needed: the releases of the public repository are read without one (GitHub allows 60
 * unauthenticated API requests an hour per IP address; a check is one request, at most every [RECHECK_MS] plus the
 * daily one). An optional token (Settings › Updates) raises that limit, or reads the releases of a private repository;
 * it is kept encrypted with the Keystore key like the Twitch login, in a store backups leave out. It goes to
 * api.github.com only: OkHttp drops it when GitHub redirects the download to its file host.
 *
 * [UpdateWorker] checks once a day (Settings › Updates › Check automatically) and posts a notification; the app shows
 * [app.ultraviolet.ui.settings.UpdatePrompt] at start. Debug builds (app.ultraviolet.debug) never update: a release
 * APK installs as a different app.
 */
@Singleton
class AppUpdates @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val cipher: TokenCipher,
) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("app_updates") }
    /** Its own store, listed in SettingsBackup.NEVER. */
    private val tokenStore = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(TOKEN_STORE) }

    private val autoCheckKey = booleanPreferencesKey("auto_check")
    private val betasKey = booleanPreferencesKey("include_betas")
    private val skippedKey = stringPreferencesKey("skipped")
    private val lastCheckKey = longPreferencesKey("last_check")
    private val notifiedKey = stringPreferencesKey("notified")
    private val snoozedKey = stringPreferencesKey("snoozed_version")
    private val snoozedUntilKey = longPreferencesKey("snoozed_until")
    private val tokenKey = stringPreferencesKey("token")
    /** The version handed to the installer: once it is installed, [UpdatedReceiver] offers to open the app again. */
    private val installingKey = stringPreferencesKey("installing")

    /** The install session waiting for the user's confirmation, abandoned when the update is started again. */
    @Volatile private var session: Int? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()

    /** Asked for from the update notification: show the update dialog even if it was put off. */
    val promptRequested = MutableStateFlow(false)

    private val lock = Mutex()

    val prefs: Flow<UpdatePrefs> = store.data.map { p ->
        UpdatePrefs(
            autoCheck = p[autoCheckKey] ?: true,
            includeBetas = p[betasKey] ?: UpdateCheck.isPrerelease(BuildConfig.VERSION_NAME),
            skipped = p[skippedKey],
            lastCheckMillis = p[lastCheckKey] ?: 0L,
        )
    }.combine(tokenStore.data.map { it[tokenKey] != null }) { p, hasToken -> p.copy(hasToken = hasToken) }

    suspend fun current(): UpdatePrefs = prefs.first()

    suspend fun setAutoCheck(on: Boolean) {
        store.edit { it[autoCheckKey] = on }
        UpdateWorker.schedule(context, on)
    }

    suspend fun setIncludeBetas(on: Boolean) {
        store.edit { it[betasKey] = on }
        check(force = true)
    }

    /** Saves the GitHub token ([token] blank: removes it) and checks again with it. */
    suspend fun setToken(token: String) {
        val t = token.trim()
        tokenStore.edit { if (t.isEmpty()) it.remove(tokenKey) else it[tokenKey] = cipher.encrypt(t) }
        check(force = true)
    }

    private suspend fun token(): String? = runCatching { tokenStore.data.first()[tokenKey]?.let(cipher::decrypt) }.getOrNull()

    /** "Skip this version": no dialog or notification for it again (a newer one is still offered). */
    suspend fun skip(version: String) {
        store.edit { it[skippedKey] = version }
        if ((_state.value as? UpdateState.Available)?.update?.version == version) _state.value = UpdateState.UpToDate
    }

    /** "Later": the start-up update chip stays away for [SNOOZE_MS] for this version. */
    suspend fun snooze(version: String, now: Long = System.currentTimeMillis()) {
        promptRequested.value = false
        store.edit { it[snoozedKey] = version; it[snoozedUntilKey] = now + SNOOZE_MS }
    }

    /** Whether the start-up update chip may show [update] now (not put off with "Later" within the last day). */
    suspend fun mayPrompt(update: AvailableUpdate, now: Long = System.currentTimeMillis()): Boolean {
        if (promptRequested.value) return true
        val p = store.data.first()
        return !(p[snoozedKey] == update.version && now < (p[snoozedUntilKey] ?: 0L))
    }

    /** Remembers that [version] was notified about, and says whether it already was (one notification per version). */
    suspend fun markNotified(version: String): Boolean {
        var already = false
        store.edit { already = it[notifiedKey] == version; it[notifiedKey] = version }
        return already
    }

    /**
     * Asks GitHub for the releases and updates [state]. Without [force], a check younger than [RECHECK_MS] is
     * not repeated. Returns the update found, if any.
     */
    suspend fun check(force: Boolean = false, now: Long = System.currentTimeMillis()): AvailableUpdate? = lock.withLock {
        if (!supported) return null
        val busy = _state.value
        if (busy is UpdateState.Downloading || busy is UpdateState.Installing) return (busy as? UpdateState.Downloading)?.update
        val p = current()
        if (!force && now - p.lastCheckMillis < RECHECK_MS && busy !is UpdateState.Idle) {
            return (busy as? UpdateState.Available)?.update
        }
        // To its end even when the screen that asked goes away (Settings closed mid-check): cancelled half-way, the
        // state would stay "Checking", with no button to check again.
        withContext(NonCancellable) {
            _state.value = UpdateState.Checking
            val result = withContext(Dispatchers.IO) { fetch() }
            store.edit { it[lastCheckKey] = now }
            result.fold(
                onSuccess = { releases ->
                    val found = UpdateCheck.newest(releases, BuildConfig.VERSION_CODE, p.includeBetas, p.skipped)
                    DebugLog.log("update", "${releases.size} releases, " + (found?.let { "newer: ${it.version}" } ?: "up to date"))
                    _state.value = found?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
                    found
                },
                onFailure = { e ->
                    val reason = (e as? Refused)?.reason ?: UpdateFailure.Network
                    DebugLog.log("update", "Check failed: $reason")
                    _state.value = UpdateState.Failed(reason)
                    null
                },
            )
        }
    }

    private class Refused(val reason: UpdateFailure) : IOException(reason.name)

    private suspend fun fetch(): Result<List<AvailableUpdate>> = runCatching {
        val request = github("$API/releases?per_page=30").header("Accept", "application/vnd.github+json").build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw Refused(refusal(r.code))
            UpdateCheck.parse(r.body.string())
        }
    }

    private suspend fun github(url: String): Request.Builder = Request.Builder().url(url)
        .header("X-GitHub-Api-Version", "2022-11-28")
        .apply { token()?.let { header("Authorization", "Bearer $it") } }

    private fun refusal(code: Int) = when (code) {
        401 -> UpdateFailure.BadToken
        404 -> UpdateFailure.NeedsToken
        403, 429 -> UpdateFailure.RateLimited
        else -> UpdateFailure.Network
    }

    /**
     * Downloads [update]'s APK, checks it, and starts Android's installer. Progress and outcome go to [state]. While
     * an earlier install still waits for the user (its confirmation notification swiped away, say), it starts over.
     */
    suspend fun install(update: AvailableUpdate) {
        if (!supported) return
        if (_state.value is UpdateState.Downloading) return
        // To its end even when the screen that started it goes away (Settings closed during the download): the
        // download can't be stopped half-way anyway, and cancelled, its finished file was thrown away as "failed".
        withContext<Unit>(NonCancellable) {
            abandonSessions()
            _state.value = UpdateState.Downloading(update, null)
            val apk = runCatching { withContext(Dispatchers.IO) { downloadOrCleanUp(update) } }.getOrElse { e ->
                val reason = (e as? Refused)?.reason ?: UpdateFailure.Network
                DebugLog.log("update", "Download failed: $reason")
                _state.value = UpdateState.Failed(reason, update)
                return@withContext
            }
            _state.value = UpdateState.Installing(update)
            store.edit { it[installingKey] = update.version }
            runCatching { withContext(Dispatchers.IO) { installApk(apk) } }.onFailure {
                DebugLog.error("update", "Installer refused the session (${it.javaClass.simpleName})")
                _state.value = UpdateState.Failed(UpdateFailure.InstallFailed, update)
            }
            apk.delete()
        }
    }

    /**
     * Abandons the install sessions this app still has open: the one waiting for the user ([session]), and any left
     * by an earlier run of the app (one that failed half-way, or whose confirmation never came): each holds a copy
     * of the APK until Android clears it out days later.
     */
    private fun abandonSessions() {
        val installer = context.packageManager.packageInstaller
        session = null
        runCatching { installer.mySessions.forEach { s -> runCatching { installer.abandonSession(s.sessionId) } } }
    }

    private suspend fun download(update: AvailableUpdate): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // an earlier, unfinished one
        val file = File(dir, "update.apk")
        // GitHub answers with a redirect to a signed link on its file host; OkHttp drops the token on the way there.
        val request = github("$API/releases/assets/${update.assetId}").header("Accept", "application/octet-stream").build()
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw Refused(refusal(r.code))
            val total = r.body.contentLength().takeIf { it > 0 } ?: update.assetSize.takeIf { it > 0 }
            var done = 0L
            var shown = -1
            r.body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val pct = total?.let { (done * 100 / it).toInt() } ?: -1
                        if (pct != shown) {
                            shown = pct
                            _state.value = UpdateState.Downloading(update, total?.let { (done.toFloat() / it).coerceIn(0f, 1f) })
                        }
                    }
                }
            }
        }
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (update.sha256 != null && got != update.sha256) {
            file.delete()
            throw Refused(UpdateFailure.Corrupt)
        }
        return file
    }

    /** [download], with a half-loaded file removed when it fails (it would sit in the cache until the next try). */
    private suspend fun downloadOrCleanUp(update: AvailableUpdate): File = try {
        download(update)
    } catch (e: Exception) {
        runCatching { File(File(context.cacheDir, "updates"), "update.apk").delete() }
        throw e
    }

    private fun installApk(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Android 12+ lets an app update itself without asking each time (it still asks if it doesn't allow it,
            // e.g. while another store owns the app's updates on Android 14+).
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        session = id
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val status = PendingIntent.getBroadcast(
                context, id,
                Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName),
                // Mutable: the installer adds the status and its confirmation screen as extras.
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            session.commit(status.intentSender)
        }
        DebugLog.log("update", "Handed to the installer")
    }

    /** Android's installer refused or the user cancelled (from [UpdateInstallReceiver]; success closes the app instead). */
    internal fun installFailed(failure: UpdateFailure, sessionId: Int = -1) {
        // An earlier session abandoned by [install] reports its end too: only the current one's counts.
        if (sessionId != -1 && sessionId != session) return
        session = null
        val update = (_state.value as? UpdateState.Installing)?.update
        _state.value = UpdateState.Failed(failure, update)
    }

    /** After an update: whether it was this app's own install of the running version (and forgets it). */
    internal suspend fun consumeInstalled(): Boolean {
        var mine = false
        store.edit { mine = it[installingKey] == BuildConfig.VERSION_NAME; it.remove(installingKey) }
        return mine
    }

    /** Whether Android lets the app install APKs (Settings › Apps › Special access › Install unknown apps). */
    fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    companion object {
        const val TOKEN_STORE = "update_token"
        const val REPO = "CyberOwl7/Ultraviolet"
        private const val API = "https://api.github.com/repos/$REPO"
        const val RECHECK_MS = 6 * 60 * 60 * 1000L
        const val SNOOZE_MS = 24 * 60 * 60 * 1000L

        /** Debug builds have their own application ID; a release APK would install beside them, not over them. */
        val supported: Boolean get() = !BuildConfig.DEBUG
    }
}

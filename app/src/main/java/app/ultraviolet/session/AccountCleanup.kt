package app.ultraviolet.session

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import app.ultraviolet.backup.CopyKeeper
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.ultraviolet.follows.Follows
import app.ultraviolet.mod.db.ModDao
import app.ultraviolet.notify.LiveCheckWorker
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.storage.SafetyCopies
import app.ultraviolet.ui.extensions.EXTENSIONS_PROFILE
import app.ultraviolet.ui.home.HomePrefs
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import app.ultraviolet.websession.WebSessionCookies
import app.ultraviolet.widget.LiveWidget
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Logging out, completely: the Twitch login (revoked at Twitch), the twitch.tv web login and every cookie or bit of
 * storage the login web view kept, a login still waiting for approval, go-live checks, the cached follows and
 * moderated channels, the whispers kept here, the Moderation tab's cached answer and feeds, and what the phone noted
 * about the account's viewing and streaming (streaks, watch stats, used rewards, Networking contacts, schedule
 * reminders, stream info presets). Kept: channels saved on the phone (they belong to the phone, not the account, and
 * work without one), the moderation notes/history in the mod database, and a copy of what the phone alone has (streak
 * records, auto-lurk's lists, watch stats, contacts, presets; no logins, whispers or reminders), which Settings ›
 * Backup & restore can put back or delete.
 */
@Singleton
class AccountCleanup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val tvLogin: TvLoginStore,
    private val pending: PendingLoginStore,
    private val settings: SettingsStore,
    private val follows: Follows,
    private val homePrefs: HomePrefs,
    private val modDao: ModDao,
    private val streaks: app.ultraviolet.streaks.WatchStreaks,
    private val dismissedBanners: app.ultraviolet.ui.chat.DismissedBanners,
    private val presence: app.ultraviolet.presence.PresenceController,
    private val lurks: app.ultraviolet.streaks.BackgroundLurk,
    private val backgroundPlayer: app.ultraviolet.streaks.BackgroundPlayer,
    private val whispers: app.ultraviolet.whispers.Whispers,
    private val sentMessages: app.ultraviolet.chat.SentMessages,
    private val sendGuard: app.ultraviolet.chat.SendGuard,
    private val slowModes: app.ultraviolet.chat.SlowModes,
    private val redeems: app.ultraviolet.ui.chat.StreamRedeemStore,
    private val watchTime: app.ultraviolet.stats.WatchTime,
    private val catchUp: app.ultraviolet.clips.CatchUpStore,
    private val liveSeen: app.ultraviolet.channels.LiveSeen,
    private val contacts: app.ultraviolet.channels.NetworkContacts,
    private val reminders: app.ultraviolet.notify.ScheduleReminders,
    private val presets: app.ultraviolet.stream.StreamPresetStore,
    private val modFeeds: app.ultraviolet.mod.ModFeeds,
    private val copies: CopyKeeper,
    @AppScope private val scope: CoroutineScope,
) {
    /** Runs in the app's scope: the start screen (and its view model) goes away halfway, when the session ends. */
    fun signOut(): Job = scope.launch { clearAll() }

    private suspend fun clearAll() {
        val userId = session.account?.userId
        settings.setGoLiveNotifications(false)
        LiveCheckWorker.schedule(context, false)
        clearAccountData(userId)
        session.signOut()
        LiveWidget.refresh(context) // it showed whom the account follows
        DebugLog.log("auth", "Logged out")
    }

    /**
     * A login with [newUserId] is about to be kept. If the data on the phone is another account's (its login ended
     * by itself, expired or revoked, without a logout, and someone else logs in now), that data goes first, as at a
     * logout: otherwise the new account would cheer, follow and show streaks with the old account's twitch.tv
     * login and records. Go-live checks stay on (they follow whoever is logged in). Call it before keeping the new
     * account's web login.
     */
    suspend fun beforeLogin(newUserId: String) {
        val previous = session.lastUserId() ?: return
        if (previous == newUserId) return
        DebugLog.log("auth", "Another account logs in: the previous account's data goes")
        clearAccountData(previous)
    }

    /** A login was kept: the "Live now" widget shows its channels right away. */
    fun afterLogin() = LiveWidget.refresh(context)

    /**
     * "Continue without login", after a login that ended by itself (expired, revoked): the twitch.tv and TV logins kept
     * with it go, or a guest's streams, watched minutes, presence and claims would still run as that account. Its
     * records stay, for logging in again with it ([beforeLogin] clears them for another one).
     */
    suspend fun beforeGuest() {
        if (session.lastUserId() == null) return
        webLogin.awaitLoaded()
        webLogin.clear()
        tvLogin.clear()
        withContext(Dispatchers.Main) {
            presence.signOut()
            WebLoginCleanup.clearWebView()
        }
    }

    private suspend fun clearAccountData(userId: String?) {
        // The streak records, auto-lurk's lists, watch stats and presets below exist nowhere else: a logout by mistake can be undone.
        copies.keep(SafetyCopies.Reason.Logout)
        stopBackgroundPlayback() // (auto-lurk's lists go below)
        webLogin.clear()
        tvLogin.clear() // the optional Android TV login (Settings) is this account's too
        wipeWebPages()
        pending.clear()
        follows.clear()
        whispers.clearAccountData()
        sentMessages.clear()
        sendGuard.clear()
        slowModes.clear()
        homePrefs.clearModTabCache()
        if (userId != null) runCatching { modDao.replaceModeratedChannels(userId, emptyList()) }
        // Before the records are wiped: the next account would find its stream already lurked.
        awaitLurksEnd()
        // Chat extras: watch streaks and reminders, dismissed banners. (Channel points and the block list are only
        // held by open screens and go with them; the chat display settings stay.)
        streaks.clearAccountData()
        dismissedBanners.clear()
        redeems.clear()
        watchTime.clear()
        catchUp.clearWatched()
        liveSeen.clear()
        contacts.clear()
        reminders.clear()
        presets.clear()
        modFeeds.clear()
    }

    /**
     * The app starts anew with another account (AccountSwitcher), and this one stays logged in: what runs or shows as
     * this account ends, its records are written to the last second. Nothing of it is deleted.
     */
    suspend fun beforeSwitch() {
        // A guest's watch stats belong to no account, so they aren't parked with one: a copy, as at a logout.
        if (session.lastUserId() == null) copies.keep(SafetyCopies.Reason.Logout)
        stopBackgroundPlayback()
        pending.clear()
        wipeWebPages()
        awaitLurksEnd()
        watchTime.saveNow()
        // Tapped later, a whisper or a go-live note would open in the other account.
        runCatching { NotificationManagerCompat.from(context).cancelAll() }
    }

    /** Background lurks and a streak save play as this account: they end with it. */
    private fun stopBackgroundPlayback() {
        lurks.stopAll(remember = false)
        if (backgroundPlayer.saving) {
            runCatching { context.stopService(android.content.Intent(context, app.ultraviolet.streaks.StreakSaveService::class.java)) }
        }
    }

    private suspend fun wipeWebPages() = withContext(Dispatchers.Main) {
        presence.signOut() // the Twitch presence page and its web session
        // What extensions stored may belong to the account that told them who it is.
        WebSessionCookies.wipeProfile(context, EXTENSIONS_PROFILE)
        // The cookies go in the background; an app that ends right after would keep them.
        withTimeoutOrNull(COOKIES_WAIT_MS) {
            suspendCancellableCoroutine { cont -> WebLoginCleanup.clearWebView { if (cont.isActive) cont.resume(Unit) } }
        }
        Unit
    }

    /**
     * A lurk told to stop notes what it lurked when its player ends, within a second, on the main thread. So this waits
     * for the lurks to end, then steps behind the last one's note.
     */
    private suspend fun awaitLurksEnd() {
        withTimeoutOrNull(LURK_END_WAIT_MS) { lurks.sessions.first { it.isEmpty() } }
        withContext(Dispatchers.Main) {}
    }

    private companion object {
        const val COOKIES_WAIT_MS = 2_000L

        /** A lurk looks at its stop flag once a second; this leaves room for a busy main thread. */
        const val LURK_END_WAIT_MS = 3_000L
    }
}

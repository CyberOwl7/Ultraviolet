package app.ultraviolet.playback

import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppTexts
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.gql.AdFreeDecision
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.LivePlayback
import app.ultraviolet.session.WebLoginHealth
import app.ultraviolet.twitch.playback.LoginRefusal
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** A line for the chat about how the stream is played (e.g. through the proxy, or ad-free). */
data class StreamNote(val text: String, val important: Boolean = false, val action: NoteAction? = null)

/**
 * The [notes] worth telling: problems always. How the stream plays otherwise is said on opening a channel only [onJoin];
 * after that when it isn't what it was [before] (null: this is the first time), unless in [focus].
 */
internal fun notesToTell(notes: List<StreamNote>, before: Set<String>?, onJoin: Boolean, focus: Boolean): List<StreamNote> =
    notes.filter { it.important || (!focus && (onJoin || (before != null && it.text !in before))) }

/** A button a stream note offers under its text in chat. */
enum class NoteAction {
    /** Log in again in the app, which renews the twitch.tv web login too (single login). */
    Relogin,
}

/** The stream to play, how it was found, and what to tell the user about it. */
data class ResolvedStream(
    val playback: LivePlayback,
    val notes: List<StreamNote>,
    /** Ad-free for the twitch.tv login, and why (the token, or the website's subscription answer); null = ads possible. */
    val adFree: AdFreeReason? = playback.adFree,
)

/**
 * Where a channel's stream comes from: the one place that decides between the user's twitch.tv login, the
 * optional third-party proxy and Twitch directly. Used by the channel screen when a stream starts and by the
 * player service when the stream's URL has to be fetched again (its token expired).
 *
 * With a twitch.tv login, Twitch is asked first, as the user: when the token it hands out is ad-free (the user is
 * subscribed to the channel or has Turbo; see AccessTokenInfo), that is the stream, and neither the proxy nor the
 * ad blocking's backup streams are needed. Otherwise the proxy (if set up) comes first, then Twitch directly.
 *
 * [benefits] (the website's subscription / Turbo answer, cached per channel) is asked at the same time as the
 * token and only fills in when the token says nothing about subscription or Turbo (AdFreeDecision); it never holds
 * up the stream for more than [BENEFITS_WAIT_MS].
 */
object StreamSource {
    suspend fun resolve(
        login: String,
        resolver: PlaybackResolver,
        proxy: SettingsStore.Proxy,
        /** The twitch.tv login's account name, if there is one. */
        webLogin: String?,
        benefits: BenefitsLookup? = null,
    ): ResolvedStream = coroutineScope {
        val notes = mutableListOf<StreamNote>()
        /** Twitch wants its integrity check even anonymously: asking it again without the proxy is pointless. */
        var integrity: PlaybackException.IntegrityRequired? = null
        val check = if (webLogin != null && benefits != null) async { runCatching { benefits.lookup(login) }.getOrNull() } else null
        // An error thrown from here ends [check] too (it runs in this scope).
        val direct: LivePlayback? = if (webLogin == null) null else catching {
            resolver.live(login)
        }.orElse { e ->
            if (e is PlaybackException.Offline) throw e
            if (e is PlaybackException.IntegrityRequired) integrity = e
            // The proxy may still work; without one, this is the answer.
            DebugLog.warn(TAG, "Stream with the twitch.tv login failed (${e.javaClass.simpleName})")
            if (!proxy.usable) throw e
            null
        }
        if (direct != null) {
            WebLoginHealth.report(!direct.authenticated && direct.loginRefusal == LoginRefusal.Expired)
            if (!direct.authenticated) {
                DebugLog.warn(TAG, "Twitch didn't accept the twitch.tv login for playback (${direct.loginRefusal}); anonymous stream")
                notes += StreamNote(
                    AppTexts.get(refusalNote(direct.loginRefusal)),
                    important = true,
                    action = NoteAction.Relogin.takeIf { direct.loginRefusal == LoginRefusal.Expired },
                )
            }
            val fromToken = direct.adFree
            // The token's own answer doesn't wait for the website's; it is only logged when it's already there.
            val known = when {
                check == null || !direct.authenticated -> null
                fromToken != null -> if (check.isCompleted) check.await() else null
                else -> withTimeoutOrNull(BENEFITS_WAIT_MS) { check.await() }
            }
            check?.cancel()
            if (fromToken != null && known != null) {
                DebugLog.log(TAG, "Website answer agrees with the token: ${AdFreeDecision.confirms(fromToken, known)}")
            }
            if (AdFreeDecision.tokenDisagrees(direct.token, direct.authenticated, known)) {
                DebugLog.log(TAG, "Playback token says not subscribed, the subscription check says ${if (known?.turbo == true) "Turbo" else "subscribed"}: going by the subscription check")
            }
            AdFreeDecision.decide(direct.token, direct.authenticated, known)?.let { reason ->
                val source = if (fromToken != null) "token" else "subscription check"
                DebugLog.log(TAG, "Ad-free for the login ($reason, from the $source): direct stream, no proxy, no ad blocking needed")
                notes += StreamNote(adFreeNote(reason, viaProxyAvoided = proxy.usable))
                return@coroutineScope ResolvedStream(direct, notes, adFree = reason)
            }
            // Why the login's stream isn't taken as ad-free (it was silent before, which hid this case).
            if (direct.authenticated) {
                val answer = when {
                    check == null -> "no subscription check"
                    known == null -> "no subscription answer in time"
                    else -> "not subscribed, no Turbo"
                }
                DebugLog.log(TAG, "Not ad-free for the login ($answer)")
            }
        }
        check?.cancel() // not needed any more (or Twitch couldn't be asked with the login)
        if (proxy.usable) {
            val viaProxy = catching {
                resolver.liveViaProxy(login, proxy.template)
            }.orElse { e ->
                if (e is PlaybackException.Offline) throw e
                DebugLog.warn(TAG, "Proxy failed (${e.javaClass.simpleName}); playing directly from Twitch")
                notes += StreamNote(AppTexts.get(R.string.note_proxy_failed, e.message.orEmpty()), important = true)
                null
            }
            if (viaProxy != null) {
                DebugLog.log(TAG, "Playing through the proxy")
                notes += StreamNote(AppTexts.get(R.string.note_proxy_used))
                return@coroutineScope ResolvedStream(viaProxy, notes)
            }
        }
        ResolvedStream(direct ?: integrity?.let { throw it } ?: resolver.live(login), notes)
    }

    /** What to tell the user when Twitch played the stream without their twitch.tv login, and what they can do. */
    @StringRes
    fun refusalNote(refusal: LoginRefusal?): Int = when (refusal) {
        LoginRefusal.Expired -> R.string.note_login_expired
        LoginRefusal.Integrity -> R.string.note_login_integrity
        LoginRefusal.TokenProxy -> R.string.note_login_token_proxy
        LoginRefusal.Other, null -> R.string.note_login_refused
    }

    private const val TAG = "playback"
    /** At most this long does a stream start wait for the website's subscription answer. */
    const val BENEFITS_WAIT_MS = 2_500L

    private fun adFreeNote(reason: AdFreeReason, viaProxyAvoided: Boolean): String {
        val why = when (reason) {
            AdFreeReason.Subscriber -> R.string.note_ad_free_subscriber
            AdFreeReason.Turbo -> R.string.note_ad_free_turbo
            AdFreeReason.NoAds -> R.string.note_ad_free_account
        }
        return AppTexts.get(if (viaProxyAvoided) R.string.note_ad_free_direct else R.string.note_ad_free_no_blocking, AppTexts.get(why))
    }
}

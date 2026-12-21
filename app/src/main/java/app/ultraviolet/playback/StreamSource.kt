package app.ultraviolet.playback

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.gql.AdFreeDecision
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.LivePlayback
import app.ultraviolet.session.WebLoginHealth
import app.ultraviolet.twitch.playback.LoginRefusal
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** A line for the chat about how the stream is played (e.g. through the proxy, or ad-free). */
data class StreamNote(val text: String, val important: Boolean = false, val action: NoteAction? = null)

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
        var direct: LivePlayback? = null
        /** Twitch wants its integrity check even anonymously: asking it again without the proxy is pointless. */
        var integrity: PlaybackException.IntegrityRequired? = null
        val check = if (webLogin != null && benefits != null) async { runCatching { benefits.lookup(login) }.getOrNull() } else null
        if (webLogin != null) {
            direct = try {
                resolver.live(login)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlaybackException.Offline) {
                check?.cancel()
                throw e
            } catch (e: Exception) {
                if (e is PlaybackException.IntegrityRequired) integrity = e
                // The proxy may still work; without one, this is the answer.
                DebugLog.warn(TAG, "Stream with the twitch.tv login failed (${e.javaClass.simpleName})")
                if (!proxy.usable) {
                    check?.cancel()
                    throw e
                }
                null
            }
        }
        if (direct != null) {
            WebLoginHealth.report(!direct.authenticated && direct.loginRefusal == LoginRefusal.Expired)
            if (!direct.authenticated) {
                DebugLog.warn(TAG, "Twitch didn't accept the twitch.tv login for playback (${direct.loginRefusal}); anonymous stream")
                notes += StreamNote(
                    refusalNote(direct.loginRefusal),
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
            try {
                val viaProxy = resolver.liveViaProxy(login, proxy.template)
                DebugLog.log(TAG, "Playing through the proxy")
                notes += StreamNote("Playing through your proxy")
                return@coroutineScope ResolvedStream(viaProxy, notes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlaybackException.Offline) {
                throw e
            } catch (e: Exception) {
                DebugLog.warn(TAG, "Proxy failed (${e.javaClass.simpleName}); playing directly from Twitch")
                notes += StreamNote("Proxy didn't work (${e.message}); playing directly from Twitch", important = true)
            }
        }
        ResolvedStream(direct ?: integrity?.let { throw it } ?: resolver.live(login), notes)
    }

    /** What to tell the user when Twitch played the stream without their twitch.tv login, and what they can do. */
    fun refusalNote(refusal: LoginRefusal?): String = when (refusal) {
        LoginRefusal.Expired ->
            "Your twitch.tv login has expired, so Turbo and subs don't apply: playing without it. Log in again to get them back"
        LoginRefusal.Integrity ->
            "Twitch wants an integrity check (only its own app can pass it) before it plays the stream as you: playing without your twitch.tv login, so ads are possible"
        LoginRefusal.TokenProxy ->
            "Asking through your token proxy, which never gets your twitch.tv login: Turbo and subs don't apply, ads are possible"
        LoginRefusal.Other, null -> "Twitch didn't accept your twitch.tv login for playback; playing without it"
    }

    private const val TAG = "playback"
    /** At most this long does a stream start wait for the website's subscription answer. */
    const val BENEFITS_WAIT_MS = 2_500L

    fun adFreeNote(reason: AdFreeReason, viaProxyAvoided: Boolean): String {
        val why = when (reason) {
            AdFreeReason.Subscriber -> "Ad-free: you're subscribed"
            AdFreeReason.Turbo -> "Ad-free: Turbo"
            AdFreeReason.NoAds -> "Ad-free for your account"
        }
        return why + if (viaProxyAvoided) " · playing directly from Twitch, not through the proxy" else " · no ad blocking needed"
    }
}

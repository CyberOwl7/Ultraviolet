package app.ultraviolet.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.ultraviolet.twitch.playback.RetryBackoff
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * How the player reacts to a failed download (a playlist or a segment):
 * - **No connection** (DNS, connect, timeout, reset): try again with a growing pause (RetryBackoff), for as long as
 *   it takes. Media3's default gives up after a few tries and the player dies; here it plays on from its buffer and
 *   picks up again when the network is back. The service shows "Reconnecting…" meanwhile.
 * - **403 / 410**: the stream's token expired (or Twitch withdrew it): fail at once, without trying other
 *   qualities first (they're signed with the same token), so the service fetches a new URL (PlaybackResilience).
 * - **Other HTTP errors** (404 while Twitch swaps servers, 5xx): Media3's handling (other qualities first, a few
 *   retries), then fail after [MAX_HTTP_RETRIES] so a stream that ended doesn't hang forever.
 */
@UnstableApi
class ResilientLoadErrorPolicy(
    private val backoff: RetryBackoff = RetryBackoff(firstMs = 1_000, maxMs = 5_000),
    /** Told about each network failure and each retry, for the "Reconnecting…" state. */
    private val onNetworkError: (attempt: Int) -> Unit = {},
) : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val e = loadErrorInfo.exception
        val code = (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return when {
            code == 403 || code == 410 -> C.TIME_UNSET
            code != null -> if (loadErrorInfo.errorCount > MAX_HTTP_RETRIES) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
            isNetworkError(e) -> {
                onNetworkError(loadErrorInfo.errorCount)
                backoff.delayMs(loadErrorInfo.errorCount)
            }
            else -> super.getRetryDelayMsFor(loadErrorInfo)
        }
    }

    /** Retrying loads never surface as a player error; only what [getRetryDelayMsFor] gives up on does. */
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = Int.MAX_VALUE

    /** An expired token fails every quality alike: don't exclude them one by one first. */
    override fun isEligibleForFallback(exception: IOException): Boolean {
        val code = (exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return code != 403 && code != 410 && super.isEligibleForFallback(exception)
    }

    companion object {
        const val MAX_HTTP_RETRIES = 6

        /** No answer at all (as opposed to an HTTP error): the connection is the problem. */
        fun isNetworkError(e: Throwable?): Boolean {
            var cause = e
            var depth = 0
            while (cause != null && depth++ < 8) {
                if (cause is HttpDataSource.InvalidResponseCodeException) return false
                if (cause is UnknownHostException || cause is ConnectException || cause is SocketTimeoutException ||
                    cause is NoRouteToHostException || cause is SocketException || cause is SSLException
                ) {
                    return true
                }
                if (cause is HttpDataSource.HttpDataSourceException && cause.cause == null) return true
                cause = cause.cause
            }
            return false
        }
    }
}

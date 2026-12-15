package app.ultraviolet.twitch

import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [block], keeping an [Exception] it throws as the failure (for [orElse]). Unlike [runCatching], a cancellation
 * is rethrown, so the coroutine still stops, and so is an [Error].
 */
inline fun <T> catching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** The value, or what [onError] makes of the [Exception] that [catching] kept. */
inline fun <R, T : R> Result<T>.orElse(onError: (Exception) -> R): R = getOrElse { onError(it as Exception) }

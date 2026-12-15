package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.banUser
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.delay

/**
 * Bans many users one after another (a bot wave), staying inside Twitch's rate limits: Helix allows a user
 * token 800 points a minute, and the bans endpoint also has an undocumented per-channel limit, so bans are
 * spaced out by [spacingMillis] and a 429 pauses for [rateLimitPauseMillis] before the same user is tried again.
 */
class BulkBan(
    private val helix: HelixClient,
    private val spacingMillis: Long = 300,
    private val rateLimitPauseMillis: Long = 10_000,
    private val maxRetries: Int = 3,
) {
    data class Progress(val done: Int, val total: Int, val failed: Int, val waitingForRateLimit: Boolean)

    data class Result(val banned: List<String>, val failed: Map<String, ModError>)

    /** Bans [userIds] in order; [onProgress] runs after each user. Cancelling stops between bans. */
    suspend fun run(
        broadcasterId: String,
        moderatorId: String,
        userIds: List<String>,
        reason: String?,
        onProgress: (Progress) -> Unit = {},
    ): Result {
        val banned = mutableListOf<String>()
        val failed = linkedMapOf<String, ModError>()
        userIds.forEachIndexed { index, userId ->
            if (index > 0) delay(spacingMillis)
            var attempt = 0
            while (true) {
                val error = catching {
                    helix.banUser(broadcasterId, moderatorId, userId, null, reason)
                    null
                }.orElse { e ->
                    ModError.from(e)
                }
                when {
                    error == null || error is ModError.AlreadyBanned -> banned += userId
                    (error is ModError.RateLimited || error is ModError.Busy) && attempt < maxRetries -> {
                        attempt++
                        onProgress(Progress(index, userIds.size, failed.size, waitingForRateLimit = true))
                        delay(rateLimitPauseMillis)
                        continue
                    }
                    else -> failed[userId] = error
                }
                break
            }
            onProgress(Progress(index + 1, userIds.size, failed.size, waitingForRateLimit = false))
        }
        return Result(banned, failed)
    }
}

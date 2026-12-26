package app.ultraviolet.streaks

import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.video.VideoRoute
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Saving a missed streak by hand: what to watch for it (the Following page, the Watch streaks window). */
class MissedStreamFinder @Inject constructor(private val helix: HelixClient, private val streaks: WatchStreaks) {
    sealed interface Result {
        /** [route] is to be opened; [clip]: there is no past broadcast, so one of the stream's clips, watched to its end. */
        data class Watch(val route: VideoRoute, val clip: Boolean) : Result
        /** Neither a past broadcast nor clips of that stream. */
        data object Nothing : Result
        data class Failed(val error: Throwable) : Result
    }

    /**
     * Finds the past broadcast of [channelId]'s missed stream (Twitch asks for 5 minutes of it; the player notes when it
     * has played that long, see [WatchStreaks.vodWatched]). Without one, a clip of that stream, watched to its end
     * (Twitch counts one of its clips too). Null: no stream of the channel is known.
     */
    suspend fun find(channelId: String, login: String, name: String, avatarUrl: String): Result? {
        val session = streaks.session(channelId) ?: return null
        val marked = streaks.prefs.first().channels.any { it.id == channelId }
        val status = streaks.status(channelId, live = false, marked = marked)
        val streamId = (status as? StreakStatus.Missed)?.streamId ?: session.streamIds.lastOrNull() ?: return null
        val archives = catching { helix.getVideos(channelId, type = "archive", first = 5).data }.orElse { return Result.Failed(it) }
        val vod = StreakStatus.pickVod(archives, session.streamIds, session.startMillis)
        if (vod != null) {
            streaks.startSaving(channelId, streamId, vod.id)
            return Result.Watch(
                VideoRoute(VideoRoute.KIND_VIDEO, vod.id, login, name, vod.title.ifBlank { vod.id }, vod.createdAt, vod.viewCount, avatarUrl),
                clip = false,
            )
        }
        // Only a clip of that stream counts (see StreakStatus.pickClips); the first is opened (see VideoPlayerViewModel).
        val clips = catching { missedStreamClips(helix, channelId, session, streaks.sawOffline(channelId, session)) }.orElse { return Result.Failed(it) }
        val first = clips.firstOrNull() ?: return Result.Nothing
        streaks.startSaving(channelId, streamId, SaveTarget.Clips(clips.map { it.id }).encode())
        return Result.Watch(
            VideoRoute(VideoRoute.KIND_CLIP, first.id, login, name, first.title.ifBlank { first.id }, first.createdAt, first.viewCount, avatarUrl),
            clip = true,
        )
    }
}

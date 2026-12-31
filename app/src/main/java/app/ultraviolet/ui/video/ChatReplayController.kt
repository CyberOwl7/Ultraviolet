package app.ultraviolet.ui.video

import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.publicapi.ReplayComment
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.common.pictures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ReplayStatus { Loading, Ready, Empty, Unavailable }

/** What the chat replay panel shows: the messages up to where the video is, and the channel's badges. */
data class ReplayUi(
    val status: ReplayStatus = ReplayStatus.Loading,
    val lines: List<ChatLine> = emptyList(),
    /** "setId/version" -> picture (Twitch's global badges and the channel's). */
    val badges: Map<String, String> = emptyMap(),
)

/** Pages can overlap: those of [page] that aren't in [ahead] or [shown] yet (two lines with one key crash the list). */
internal fun newComments(page: List<ReplayComment>, ahead: Collection<ReplayComment>, shown: Collection<ChatLine>): List<ReplayComment> {
    val known = HashSet<String>()
    ahead.mapTo(known) { it.message.id }
    shown.forEach { line -> (line as? ChatLine.Message)?.let { known += it.message.id } }
    return page.filter { it.message.id.isEmpty() || known.add(it.message.id) }
}

/**
 * A video's chat replay, kept in step with the video: messages are read a page ahead from where it is (from the
 * point it jumped to after a seek) and shown once the video reaches them. 7TV/BTTV/FFZ emotes and badges are the
 * channel's, as in live chat. [position] is read on the main thread (the player's).
 */
class ChatReplayController(
    private val scope: CoroutineScope,
    private val gql: ViewerGql,
    private val roomEmotes: RoomEmotes,
    private val directory: ChannelDirectory,
    private val videoId: String,
    /** The channel's login (looked up first for a video opened from a link); blank when unknown. */
    private val login: suspend () -> String,
    private val position: () -> Long,
) {
    private val _ui = MutableStateFlow(ReplayUi())
    val ui: StateFlow<ReplayUi> = _ui.asStateFlow()

    private var channelId: String? = null
    private val ahead = ArrayDeque<ReplayComment>()
    private val shown = ArrayDeque<ChatLine>()
    private var cursor: String? = null
    private var hasNext = false
    private var fetching: Job? = null
    private var lastPosition = -1L
    /** After a failed page read: no new read before this time (ms), waiting longer after each failure in a row. */
    private var pageRetryAt = 0L
    private var pageFailures = 0
    private var loop: Job? = null

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            val name = login()
            val user = if (name.isBlank()) null else catching { directory.user(name) }.getOrNull()
            if (user == null) {
                DebugLog.warn("video", "Chat replay: the video's channel wasn't found")
                _ui.update { it.copy(status = ReplayStatus.Unavailable) }
                return@launch
            }
            channelId = user.id
            launch { catching { roomEmotes.load(user.id) } }
            launch {
                val sets = catching { directory.badges(user) }.getOrDefault(emptyList())
                _ui.update { it.copy(badges = sets.pictures()) }
            }
            while (isActive) {
                follow(position())
                delay(STEP_MS)
            }
        }
    }

    /** Again from where the video is (after "Try again"). */
    fun retry() {
        lastPosition = -1L
        _ui.update { it.copy(status = ReplayStatus.Loading) }
        start()
    }

    private fun follow(at: Long) {
        val jumped = lastPosition < 0 || at < lastPosition - BACK_JUMP_MS || at > lastPosition + FORWARD_JUMP_MS
        lastPosition = at
        if (jumped) {
            restartAt(at)
            return
        }
        release(at)
    }

    /** The video jumped (or just started): read from there, with nothing shown from before. */
    private fun restartAt(at: Long) {
        val id = channelId ?: return
        fetching?.cancel()
        ahead.clear()
        shown.clear()
        cursor = null
        hasNext = false
        pageRetryAt = 0L
        pageFailures = 0
        _ui.update { it.copy(lines = emptyList(), status = if (it.status == ReplayStatus.Unavailable) it.status else ReplayStatus.Loading) }
        fetching = scope.launch {
            catching { gql.videoComments(videoId, id, offsetSeconds = (at / 1000).toInt()) }
                .onSuccess { page ->
                    ahead += newComments(page.comments, ahead, shown)
                    cursor = page.cursor
                    hasNext = page.hasNext
                    _ui.update { it.copy(status = if (page.comments.isEmpty() && !page.hasNext) ReplayStatus.Empty else ReplayStatus.Ready) }
                    release(lastPosition)
                }
                .onFailure { e ->
                    DebugLog.warn("video", "Chat replay not available: ${e.javaClass.simpleName}")
                    _ui.update { it.copy(status = ReplayStatus.Unavailable) }
                    loop?.cancel()
                }
        }
    }

    /** Shows the messages the video has reached, and reads the next page when few are left ahead. */
    private fun release(at: Long) {
        val id = channelId ?: return
        var added = false
        while (ahead.isNotEmpty() && ahead.first().offsetSeconds * 1000L <= at) {
            val c = ahead.removeFirst()
            shown.addLast(ChatLine.Message(roomEmotes.resolve(c.message, id), deleted = false, mentionsMe = false))
            added = true
        }
        while (shown.size > MAX_SHOWN) shown.removeFirst()
        if (added) _ui.update { it.copy(lines = shown.toList(), status = ReplayStatus.Ready) }
        if (ahead.size < READ_AHEAD_BELOW && hasNext && fetching?.isActive != true &&
            System.currentTimeMillis() >= pageRetryAt
        ) {
            val from = cursor ?: return
            fetching = scope.launch {
                catching { gql.videoComments(videoId, id, cursor = from) }.onSuccess { page ->
                    // A seek may have started over meanwhile (its own read replaces this one's cursor).
                    if (cursor != from) return@onSuccess
                    ahead += newComments(page.comments, ahead, shown)
                    cursor = page.cursor
                    hasNext = page.hasNext
                    pageFailures = 0
                }.onFailure { e ->
                    if (cursor != from) return@onFailure
                    pageFailures++
                    pageRetryAt = System.currentTimeMillis() + (RETRY_MS shl (pageFailures - 1).coerceAtMost(5))
                    DebugLog.warn("video", "Chat replay page failed ($pageFailures in a row): ${e.javaClass.simpleName}")
                }
            }
        }
    }

    private companion object {
        const val STEP_MS = 300L
        const val BACK_JUMP_MS = 2_000L
        const val FORWARD_JUMP_MS = 30_000L
        const val READ_AHEAD_BELOW = 20
        const val MAX_SHOWN = 400
        /** First wait after a failed page read; doubles per failure in a row, up to 32x (64 s). */
        const val RETRY_MS = 2_000L
    }
}

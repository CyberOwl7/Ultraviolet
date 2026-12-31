package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.CatchUpState
import app.ultraviolet.twitch.playback.VariantRestriction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** The channel whose stream the player has. */
data class PlayingChannel(val login: String, val displayName: String, val avatarUrl: String?)

/** Text typed in a channel's chat box and not sent yet, with the cursor (selection [start] to [end]). */
data class ChatDraft(val channel: String, val text: String, val start: Int, val end: Int)

/** What the screens ask the playback service to do with the stream. */
enum class PlayerCommand {
    /** Reload the stream in place and go back to live ("refresh"). */
    Restart,
    /** Jump to the live edge without reloading. */
    JumpToLive,
    /** Stop and forget the stream (the mini player's close button). */
    Stop,
    /** Pause (rewinding into the past broadcast); played again, it resumes at live. */
    Pause,
}

/** Per-stream choices that outlive the channel screen (the mini player keeps playing with them). */
data class StreamChoices(
    /** Lurk mode: muted, lowest quality, video folded away. Still a normal viewer of the stream. */
    val lurking: Boolean = false,
    /** Lurking with the sound left on (Settings › Picture-in-picture & background): lowest quality, not muted. */
    val lurkSound: Boolean = false,
    /** Lurk was switched on by the app (leaving it, PiP), not by the user: coming back may end it. */
    val lurkAuto: Boolean = false,
    /** Only Twitch's audio rendition (saves most of the data). */
    val audioOnly: Boolean = false,
) {
    /**
     * Which qualities the player may load; [soundOnly]: the network's quality or the data saver asks for audio only.
     * Lurking wins over audio only (it is meant to look like a viewer), but not the lurk with sound the app switches on
     * out of sight: that is there to save, and the lowest video is more data than the sound alone.
     */
    fun restriction(soundOnly: Boolean = false): VariantRestriction {
        val onlySound = audioOnly || soundOnly
        return when {
            lurking && !(onlySound && lurkAuto && lurkSound) -> VariantRestriction.LowestVideo
            onlySound -> VariantRestriction.AudioOnly
            else -> VariantRestriction.None
        }
    }
}

/**
 * The stream that is playing, shared between the channel screen, the in-app mini player and the playback service.
 * The service owns the player; this is how the screens tell it what they want without holding on to each other.
 */
@Singleton
class NowPlaying @Inject constructor() {
    private val _channel = MutableStateFlow<PlayingChannel?>(null)
    val channel: StateFlow<PlayingChannel?> = _channel.asStateFlow()

    private val _choices = MutableStateFlow(StreamChoices())
    val choices: StateFlow<StreamChoices> = _choices.asStateFlow()

    /** How loud it plays when not muted; the slider sets it, the service keeps each channel's own (ChannelPlayback). */
    val level = StreamLevel()

    private val _commands = MutableSharedFlow<PlayerCommand>(extraBufferCapacity = 8)
    val commands: SharedFlow<PlayerCommand> = _commands

    private val _stats = MutableStateFlow<LiveStats?>(null)
    /** Latency, buffer, speed and quality of the stream, about once a second while it plays (from the service). */
    val stats: StateFlow<LiveStats?> = _stats.asStateFlow()

    /**
     * The chat box's unsent text while this stream goes on: the box leaves the screen in picture-in-picture and the
     * channel screen goes when minimized, which lost a half-written message. Kept for the playing channel only:
     * another channel or leaving the stream ([cleared]) drops it.
     */
    @Volatile
    var chatDraft: ChatDraft? = null
        set(value) {
            // Another channel's box (opened while this one plays in the mini player) changes nothing here.
            if (value != null && value.channel != _channel.value?.login) return
            field = value?.takeIf { it.text.isNotEmpty() }
        }

    /** The choices the stream of a raided channel starts with, and until when (see [carryChoices]). */
    private data class Carried(val login: String, val choices: StreamChoices, val untilMs: Long)

    private var carried: Carried? = null

    /** The channels whose streams were started last, the latest first (it may play or not); two are enough. */
    private var latest: List<String> = emptyList()

    /** The channel watched before [login], for going back to it from the player's stream switcher; null: none yet. */
    fun previousTo(login: String): String? = latest.firstOrNull { it != login.lowercase() }

    /**
     * A raid out of [from] to [to] is followed by itself: if [from] is what plays, [to] starts with its choices, so a
     * muted lurk doesn't turn into a stream at full volume (and full quality) without anyone touching the phone.
     */
    fun carryChoices(from: String, to: String, now: Long = System.currentTimeMillis()) {
        carried = if (_channel.value?.login == from) Carried(to.lowercase(), _choices.value, now + CARRY_MS) else null
    }

    /**
     * A channel screen started (or resumed) [channel]'s stream. Choices carry over only for the same channel or a raid
     * followed ([carryChoices]), the chat draft only for the same channel.
     */
    fun started(channel: PlayingChannel, now: Long = System.currentTimeMillis()) {
        if (_channel.value?.login != channel.login) {
            _choices.value = carried?.takeIf { it.login == channel.login && now <= it.untilMs }?.choices ?: StreamChoices()
            chatDraft = null
        }
        carried = null
        channel.login.lowercase().let { latest = (listOf(it) + (latest - it)).take(2) }
        _channel.value = channel
    }

    /** Lurk on (muted unless [sound]) or off; [auto]: the app did it (see [StreamChoices.lurkAuto]). */
    fun setLurking(on: Boolean, sound: Boolean = false, auto: Boolean = false) =
        _choices.update { it.copy(lurking = on, lurkSound = on && sound, lurkAuto = on && auto) }

    /** Ends a lurk the app switched on by itself ([StreamChoices.lurkAuto]), also one a followed raid would take along. */
    fun endAutoLurk() {
        if (_choices.value.lurking && _choices.value.lurkAuto) setLurking(false)
        carried = carried?.let { if (it.choices.lurkAuto) it.copy(choices = StreamChoices(audioOnly = it.choices.audioOnly)) else it }
    }

    fun setAudioOnly(on: Boolean) = _choices.update { it.copy(audioOnly = on) }

    fun send(command: PlayerCommand) {
        _commands.tryEmit(command)
    }

    /** The stream stopped for good (left the channel without the mini player, or closed the mini player). */
    fun cleared() {
        _channel.value = null
        chatDraft = null
        _choices.value = StreamChoices()
        _stats.value = null
        _connection.value = ConnectionStatus.Ok
    }

    internal fun publish(stats: LiveStats?) {
        _stats.value = stats
    }

    private val _connection = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Ok)
    /** Whether the stream is reachable: shown on the player instead of a frozen picture (see PlaybackResilience). */
    val connection: StateFlow<ConnectionStatus> = _connection.asStateFlow()

    internal fun publishConnection(status: ConnectionStatus) {
        _connection.value = status
    }

    private companion object {
        /** A raided channel that starts later than this (it was offline) starts like any other. */
        const val CARRY_MS = 60_000L
    }
}

/** How the connection to the stream is doing. */
sealed interface ConnectionStatus {
    data object Ok : ConnectionStatus
    /** No network: playing what's buffered, then waiting for it to come back. */
    data object Offline : ConnectionStatus
    /** Loading failed; trying again ([attempt] of the current run). */
    data class Reconnecting(val attempt: Int) : ConnectionStatus
    /** Gave up for now; the user can try again. */
    data class Failed(val message: String) : ConnectionStatus
    /** Stopped by Settings › Data saver on a metered network; "Play anyway" lets it play. */
    data object DataSaver : ConnectionStatus
}

/** One look at how the live stream is doing. Times in ms; null where unknown. */
data class LiveStats(
    /** Behind the broadcaster (Twitch's "latency to broadcaster"), corrected for the phone's clock. */
    val latencyMs: Long?,
    /** The latency the player aims for right now (the mode's target plus any back-off after stalls). */
    val targetMs: Long,
    /** How far behind that target: what catching up works off. */
    val behindTargetMs: Long?,
    val bufferMs: Long,
    /** The speed it plays at right now (stepless, see CatchUp). */
    val speed: Float,
    /** The speed it is gliding towards. */
    val desiredSpeed: Float,
    /** The catch-up setting: the fastest it goes. */
    val maxSpeed: Float,
    val state: CatchUpState,
    val lowLatency: Boolean,
    val width: Int?,
    val height: Int?,
    val frameRate: Float?,
    /** The quality's bitrate as Twitch announces it. */
    val bitrate: Long?,
    /** The connection's measured throughput. */
    val bandwidth: Long?,
    val droppedFrames: Int,
    val stalls: Int,
    /** Bytes downloaded since the stream started. */
    val bytesLoaded: Long,
    /** How far the phone's clock is ahead of Twitch's (already taken out of [latencyMs]). */
    val clockCorrectionMs: Long?,
    /** Playing Twitch's prefetch segments (the segment being broadcast right now). */
    val prefetch: Boolean,
    /** The channel has Twitch's low latency on (null until known); without it, about 3.5 s is the least possible. */
    val channelLowLatency: Boolean?,
    val restriction: VariantRestriction,
    /** The latency governor's target: where it is, its floor, why, and when it was last raised. */
    val target: TargetInfo? = null,
    /** Where dropped or missing frames most likely come from right now; null while playback is smooth. */
    val frameDrops: FrameDropVerdict? = null,
    /** The picture is moving (not paused, buffering or stalled): what the minute-watched reports count. */
    val playing: Boolean = false,
    /**
     * For the debug report, how [latencyMs] is made: Media3's live offset as measured (the phone's clock minus the
     * program time Media3 gives the media) ...
     */
    val rawOffsetMs: Long? = null,
    /**
     * ... minus [clockCorrectionMs], minus [timestampErrorMs] once measured at the live edge. Not part of it: this
     * program-time drift (Twitch's program times minus Media3's), for the record.
     */
    val programDriftMs: Long? = null,
    /** How far Twitch's timestamps put Media3's offset off (measured at the live edge); null: not yet known. */
    val timestampErrorMs: Long? = null,
)

package app.ultraviolet.twitch.obs

import kotlinx.serialization.json.JsonObject
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Base64

/** Where OBS listens. obs-websocket's default port is 4455; [password] is empty when authentication is off. */
data class ObsConfig(val host: String, val port: Int = DEFAULT_PORT, val password: String = "") {
    /** ws:// only: obs-websocket has no TLS. IPv6 literals need brackets in a URL. */
    val url: String get() = "ws://${if (':' in host && !host.startsWith("[")) "[$host]" else host}:$port"

    /** Without the password: a config is part of the connection's state, which may end up in a log. */
    override fun toString() = "ObsConfig($host:$port, password ${password.isNotEmpty()})"

    companion object {
        const val DEFAULT_PORT = 4455

        /**
         * The host, and the port when it has one, of what was typed or pasted: "ws://192.168.1.5:4455", "[fe80::1]:4455",
         * a bare IPv6 address (which can't carry a port).
         */
        fun parseAddress(text: String): Pair<String, Int?> {
            val address = text.trim().removePrefix("ws://").removePrefix("wss://").trimEnd('/')
            return when {
                address.startsWith("[") -> address.substringAfter('[').substringBefore(']') to address.substringAfter("]:", "").toIntOrNull()
                address.count { it == ':' } == 1 -> address.substringBefore(':') to address.substringAfter(':').toIntOrNull()
                else -> address to null
            }
        }
    }
}

object ObsAuth {
    /**
     * obs-websocket v5's challenge response: base64(sha256(base64(sha256(password + salt)) + challenge)). The
     * password itself never goes over the (unencrypted) connection.
     */
    fun authentication(password: String, salt: String, challenge: String): String {
        val secret = base64Sha256(password + salt)
        return base64Sha256(secret + challenge)
    }

    private fun base64Sha256(text: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    /**
     * True when [host] looks like it's on the home network or a VPN such as Tailscale: private, loopback and
     * link-local IPs, Tailscale's 100.64.0.0/10 and MagicDNS (`*.ts.net`), `.local`/`.lan`/`.home.arpa` names and
     * dotless hostnames. Used to warn before sending OBS commands in clear text across the internet. Never resolves
     * names (no network access).
     */
    fun isLocalHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase().trimEnd('.')
        if (h.isEmpty()) return false
        if ('.' !in h && ':' !in h) return true // "obs-pc": a LAN/VPN name
        if (LOCAL_SUFFIXES.any { h.endsWith(it) }) return true
        val ip = parseIpLiteral(h) ?: return false
        if (ip.isSiteLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress) return true
        val b = ip.address
        return when (b.size) {
            4 -> (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64 // 100.64.0.0/10 (Tailscale, CGNAT)
            16 -> (b[0].toInt() and 0xFE) == 0xFC // fc00::/7 unique local (Tailscale uses fd7a:115c:a1e0::/48)
            else -> false
        }
    }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal", ".ts.net")

    /** An InetAddress for an IP literal only; host names return null instead of being looked up. */
    private fun parseIpLiteral(h: String): InetAddress? {
        val looksLikeIp = h.all { it.isDigit() || it == '.' } && h.count { it == '.' } == 3 ||
            (':' in h && h.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' })
        return if (looksLikeIp) runCatching { InetAddress.getByName(h) }.getOrNull() else null
    }
}

/** A scene, in the order OBS shows them (top first). */
data class ObsScene(val name: String, val uuid: String)

data class ObsSceneList(val current: String?, val scenes: List<ObsScene>)

/** GetStreamStatus. Frame counts are cumulative since the stream started. */
data class ObsStreamStatus(
    val active: Boolean,
    val reconnecting: Boolean = false,
    val timecode: String = "",
    val durationMs: Long = 0,
    /** 0..1; how far behind the network output is. */
    val congestion: Double = 0.0,
    val bytes: Long = 0,
    /** Frames dropped because of the network (OBS's "Dropped Frames (Network)"). */
    val skippedFrames: Long = 0,
    val totalFrames: Long = 0,
)

data class ObsRecordStatus(
    val active: Boolean,
    val paused: Boolean = false,
    val timecode: String = "",
    val durationMs: Long = 0,
    val bytes: Long = 0,
)

/** GetStats. Frame counts are cumulative since OBS started. */
data class ObsStats(
    val cpuUsage: Double = 0.0,
    val memoryUsageMb: Double = 0.0,
    val activeFps: Double = 0.0,
    val averageFrameRenderTimeMs: Double = 0.0,
    val renderSkippedFrames: Long = 0,
    val renderTotalFrames: Long = 0,
    /** Frames skipped by the encoder ("Skipped Frames due to encoding lag"). */
    val outputSkippedFrames: Long = 0,
    val outputTotalFrames: Long = 0,
)

/** An input (source) with its mute state and volume (dB); only inputs with audio have them. */
data class ObsInput(val name: String, val uuid: String, val kind: String, val muted: Boolean, val volumeDb: Double? = null)

/** A scene transition; [fixed] ones (such as Cut) have no duration to set. */
data class ObsTransition(val name: String, val kind: String, val fixed: Boolean)

/** The transitions, the one in use and its duration (null when it has none). */
data class ObsTransitions(val current: String?, val durationMs: Int?, val fixed: Boolean, val transitions: List<ObsTransition>)

/** A source in a scene ([id] is OBS's sceneItemId), shown ([enabled]) or hidden. */
data class ObsSceneItem(val id: Int, val sourceName: String, val enabled: Boolean, val index: Int, val isGroup: Boolean = false)

/** What OBS reports on its own, decoded from obs-websocket Event messages (op 5). */
sealed interface ObsEvent {
    data class SceneChanged(val sceneName: String) : ObsEvent
    /** [state] is e.g. OBS_WEBSOCKET_OUTPUT_STARTING / _STARTED / _STOPPING / _STOPPED / _RECONNECTING. */
    data class StreamStateChanged(val active: Boolean, val state: String) : ObsEvent
    data class RecordStateChanged(val active: Boolean, val state: String, val path: String?) : ObsEvent
    data class InputMuteChanged(val inputName: String, val muted: Boolean) : ObsEvent
    /** A scene was added, removed, renamed or reordered: reload the scene list. */
    data object ScenesChanged : ObsEvent
    /** An input was added, removed or renamed: reload the inputs. */
    data object InputsChanged : ObsEvent
    /** OBS is closing. */
    data object Exiting : ObsEvent
    data class StudioModeChanged(val enabled: Boolean) : ObsEvent
    data class PreviewSceneChanged(val sceneName: String) : ObsEvent
    data class TransitionChanged(val name: String) : ObsEvent
    data class TransitionDurationChanged(val ms: Int) : ObsEvent
    /** A transition was added, removed or renamed: reload them. */
    data object TransitionsChanged : ObsEvent
    data class SceneItemEnabledChanged(val sceneName: String, val itemId: Int, val enabled: Boolean) : ObsEvent
    /** A source was added to, removed from or moved in [sceneName]: reload its sources. */
    data class SceneItemsChanged(val sceneName: String) : ObsEvent
    data class ReplayBufferStateChanged(val active: Boolean) : ObsEvent
    data class ReplaySaved(val path: String?) : ObsEvent
    data class InputVolumeChanged(val inputName: String, val db: Double) : ObsEvent
    data class Other(val type: String, val data: JsonObject) : ObsEvent
}

/**
 * The stream health numbers OBS shows in its Stats dock, from two consecutive samples: [bitrateKbps] needs the
 * previous sample (bytes sent in between); the frame percentages are cumulative like OBS's.
 */
data class StreamHealth(
    val bitrateKbps: Int?,
    val droppedFramesPercent: Double,
    val droppedFrames: Long,
    val skippedFramesPercent: Double,
    val skippedFrames: Long,
    val renderLagPercent: Double,
    val renderLagFrames: Long,
    val fps: Double,
    val cpuPercent: Double,
    val congestion: Double,
) {
    /** One poll of OBS: stream status and stats, taken at [atMillis] (wall clock). */
    data class Sample(val stream: ObsStreamStatus, val stats: ObsStats, val atMillis: Long)

    companion object {
        fun of(previous: Sample?, current: Sample): StreamHealth {
            val s = current.stream
            val st = current.stats
            return StreamHealth(
                bitrateKbps = bitrate(previous, current),
                droppedFramesPercent = percent(s.skippedFrames, s.totalFrames),
                droppedFrames = s.skippedFrames,
                skippedFramesPercent = percent(st.outputSkippedFrames, st.outputTotalFrames),
                skippedFrames = st.outputSkippedFrames,
                renderLagPercent = percent(st.renderSkippedFrames, st.renderTotalFrames),
                renderLagFrames = st.renderSkippedFrames,
                fps = st.activeFps,
                cpuPercent = st.cpuUsage,
                congestion = s.congestion,
            )
        }

        /**
         * kbit/s between two samples of the same running stream. Uses OBS's own output duration when both have one
         * (not skewed by how long the requests took), else the wall clock. Null when not streaming, at the first
         * sample, or after a restart (bytes went down).
         */
        fun bitrate(previous: Sample?, current: Sample): Int? {
            if (previous == null || !previous.stream.active || !current.stream.active) return null
            val bytes = current.stream.bytes - previous.stream.bytes
            if (bytes < 0) return null
            val outputMs = current.stream.durationMs - previous.stream.durationMs
            val ms = if (previous.stream.durationMs > 0 && outputMs > 0) outputMs else current.atMillis - previous.atMillis
            if (ms <= 0) return null
            return (bytes * 8 / ms).toInt() // bytes*8 bits per ms == kbit/s
        }

        private fun percent(part: Long, total: Long): Double = if (total <= 0) 0.0 else part * 100.0 / total
    }
}

/** obs-websocket refused a request: [code] is a RequestStatus (e.g. 501 OutputRunning, 600 ResourceNotFound). */
class ObsRequestException(val requestType: String, val code: Int, val comment: String?) :
    Exception("OBS refused $requestType ($code${comment?.let { ": $it" } ?: ""})")

/** There is no identified connection to OBS right now (or it closed while waiting for an answer). */
class ObsNotConnectedException(message: String = "Not connected to OBS") : Exception(message)

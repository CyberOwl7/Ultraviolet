package app.ultraviolet.playback

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.BandwidthMeter
import app.ultraviolet.twitch.playback.LiveBandwidth

/**
 * The player's bandwidth meter, fed per downloaded segment (see LiveBandwidth for why: Media3's own meter takes
 * low-latency segments, which arrive at the speed they're broadcast, for a slow connection and lowers the quality
 * step by step). The playback service reports each finished media segment with [onSegmentLoaded].
 */
@UnstableApi
class LiveBandwidthMeter(initialBitsPerSecond: Long) : BandwidthMeter {
    private val estimator = LiveBandwidth(initialBitsPerSecond)
    private val events = BandwidthMeter.EventListener.EventDispatcher()
    private var lastSampleAt = SystemClock.elapsedRealtime()

    /** The kind of network the segments come over (null until known), see [onNetwork]. */
    @Volatile private var metered: Boolean? = null

    fun onSegmentLoaded(bytes: Long, loadMs: Long, mediaMs: Long) {
        estimator.onSegmentLoaded(bytes, loadMs, mediaMs)
        val now = SystemClock.elapsedRealtime()
        metered?.let { BandwidthMemory.remember(it, BandwidthMemory.Known(estimator.estimate, estimator.best), now) }
        events.bandwidthSample((now - lastSampleAt).toInt(), bytes, estimator.estimate)
        lastSampleAt = now
    }

    /**
     * The network is known, or changed between Wi-Fi and mobile data: the estimate moves to what that network
     * managed before (BandwidthMemory), or conservatively onto mobile data, so the next segments come in a quality
     * the new connection can carry instead of stalling on the old network's. [guessBps]: Media3's guess for it.
     */
    fun onNetwork(metered: Boolean, guessBps: Long, log: (String) -> Unit = {}) {
        val old = this.metered
        if (old == metered) return
        this.metered = metered
        val now = SystemClock.elapsedRealtime()
        val next = BandwidthMemory.onSwitch(old, metered, BandwidthMemory.Known(estimator.estimate, estimator.best), guessBps, now) ?: return
        estimator.reset(next.estimate, next.ceiling)
        log("Bandwidth estimate ${next.estimate / 1000} kbit/s for ${if (metered) "mobile data" else "Wi-Fi"}")
    }

    override fun getBitrateEstimate(): Long = estimator.estimate

    /** Samples come from finished segments, not from watching transfers. */
    override fun getTransferListener(): TransferListener? = null

    override fun addEventListener(eventHandler: Handler, eventListener: BandwidthMeter.EventListener) =
        events.addListener(eventHandler, eventListener)

    override fun removeEventListener(eventListener: BandwidthMeter.EventListener) = events.removeListener(eventListener)
}

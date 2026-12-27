package app.ultraviolet.downloads

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.work.ExistingWorkPolicy
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.RestoredSound
import app.ultraviolet.settings.DataSaver
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import app.ultraviolet.twitch.text
import app.ultraviolet.ui.video.VideoRoute
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Past broadcasts and videos saved on the phone to watch offline (Media3's DownloadManager): one HLS quality of the
 * video, its segments in an app-private cache that nothing evicts, run by [VideoDownloadService] (a foreground
 * service with a progress notification; [DownloadResumeWorker] goes on with them once a lost network is back). The video
 * player reads the same cache, so a finished download plays without a network and a partial one plays what it has.
 * Clips are short MP4s and are saved as files of the user's own instead ([ClipSaves]).
 */
@OptIn(UnstableApi::class)
@Singleton
class VideoDownloads @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val resolver: VideoPlaybackResolver,
    private val restoredSound: RestoredSound,
    private val dataSaver: DataSaver,
    @AppScope private val scope: CoroutineScope,
) {
    /** A download and what the list shows about it. */
    data class Item(
        val route: VideoRoute,
        val state: Int,
        val percent: Float,
        val bytes: Long,
        val quality: String,
    ) {
        val done: Boolean get() = state == Download.STATE_COMPLETED
        val failed: Boolean get() = state == Download.STATE_FAILED
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val database by lazy { DownloadDatabase(context) }
    val cache: SimpleCache by lazy { SimpleCache(File(context.filesDir, "downloads"), NoOpCacheEvictor(), database) }
    private val upstream by lazy { OkHttpDataSource.Factory(http) }

    /**
     * The downloader's network side. Usher's playlist address carries Twitch's token, which runs out within a day:
     * a download resumed later (after a restart, a lost network, or started again after it failed) would be refused.
     * So usher's address is asked for afresh each time the downloader reads it; the segments' addresses (absolute,
     * on Twitch's CDN, unsigned) don't run out. The cache keeps the original address as its key, so playback finds it.
     *
     * Parts Twitch muted are saved with their sound where it still has it ([RestoredSound]), under the muted file's address:
     * saved soon after the stream, a video keeps its sound for good.
     */
    private val downloadUpstream by lazy {
        ResolvingDataSource.Factory(restoredSound.factory(upstream, RestoredSound.SAVING_MS)) { spec -> freshUsher(spec) }
    }

    /** On the downloader's loading thread (blocking is fine there). */
    private fun freshUsher(spec: DataSpec): DataSpec {
        if (spec.uri.host != USHER_HOST) return spec
        val id = spec.uri.lastPathSegment?.removeSuffix(".m3u8")?.takeIf { it.isNotBlank() } ?: return spec
        val fresh = runCatching { runBlocking { resolver.video(id).url } }
            .onFailure { DebugLog.warn("downloads", "Fresh playlist address not found (${it.javaClass.simpleName})") }
            .getOrNull() ?: return spec
        return spec.withUri(Uri.parse(fresh))
    }

    val manager: DownloadManager by lazy {
        DownloadManager(context, database, cache, downloadUpstream, Executors.newFixedThreadPool(2)).apply {
            maxParallelDownloads = 1
            scope.launch(Dispatchers.Main) { followDataSaver(this@apply) }
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) {
                    if (finalException != null) DebugLog.warn("downloads", "Download stopped (${finalException.javaClass.simpleName})")
                    refresh()
                    if (download.state == Download.STATE_COMPLETED) keepIndex()
                }
                // Planned now, not when the service stops: Android may end the app while a download waits.
                override fun onWaitingForRequirementsChanged(manager: DownloadManager, waitingForRequirements: Boolean) {
                    if (waitingForRequirements && !DownloadResumeWorker.running) DownloadResumeWorker.schedule(context, manager.requirements, ExistingWorkPolicy.REPLACE)
                }
                override fun onDownloadRemoved(manager: DownloadManager, download: Download) {
                    refresh()
                    keepIndex()
                }
                override fun onInitialized(manager: DownloadManager) {
                    refresh()
                    keepIndex()
                }
            })
        }
    }

    /** Settings › Data saver, with anything set for mobile data: downloads wait for an unmetered network. */
    private suspend fun followDataSaver(manager: DownloadManager) {
        dataSaver.holdsDownloads.collect { hold ->
            manager.requirements = Requirements(if (hold) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)
        }
    }

    /** Whenever the app comes on screen, downloads that were cut off (the app was ended, the phone restarted) go on. */
    fun start() {
        scope.launch(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collect { shown ->
                // (Without the folder nothing was ever downloaded.)
                if (!shown || VideoDownloadService.running || !File(context.filesDir, "downloads").exists() || !unfinished()) return@collect
                runCatching { DownloadService.start(context, VideoDownloadService::class.java) }
            }
        }
    }

    /** Whether there are downloads still to be loaded. Main thread. */
    suspend fun unfinished(): Boolean {
        val index = manager.downloadIndex
        return withContext(Dispatchers.IO) {
            runCatching {
                index.getDownloads(Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_RESTARTING).use { it.count > 0 }
            }.getOrDefault(false)
        }
    }

    /** Whether all of video [id] is on the phone. Main thread. */
    suspend fun isComplete(id: String): Boolean {
        val index = manager.downloadIndex
        return withContext(Dispatchers.IO) { runCatching { index.getDownload(id)?.state == Download.STATE_COMPLETED }.getOrDefault(false) }
    }

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    /** Newest first. Progress is read again by [refresh] (the list polls it while shown). */
    val items: StateFlow<List<Item>> get() {
        manager // created on first use: its listener fills the list once it has read its index
        return _items.asStateFlow()
    }

    private fun keepIndex() {
        scope.launch(indexReads) { database.keepCopy() }
    }

    /** One index read at a time, in order, off the main thread (the list polls every second while shown). */
    private val indexReads = Dispatchers.IO.limitedParallelism(1)

    /**
     * Re-reads every download (progress isn't announced by the manager, only state changes). On the main thread,
     * where the manager lives: its running downloads are taken there, its index (a database) is read on [indexReads].
     */
    fun refresh() {
        val running = manager.currentDownloads.associateBy { it.request.id }
        val index = manager.downloadIndex
        scope.launch(indexReads) {
            val all = runCatching {
                buildList { index.getDownloads().use { c -> while (c.moveToNext()) add(c.download) } }
            }.getOrElse { return@launch }
            _items.value = all.map { running[it.request.id] ?: it }.mapNotNull { d -> item(d) }.sortedByDescending { it.route.createdAt }
        }
    }

    private fun item(d: Download): Item? {
        val meta = runCatching { json.decodeFromString(Meta.serializer(), String(d.request.data, Charsets.UTF_8)) }.getOrNull() ?: return null
        val percent = if (d.state == Download.STATE_COMPLETED) 100f else d.percentDownloaded.coerceAtLeast(0f)
        return Item(meta.route, d.state, percent, d.bytesDownloaded, meta.quality)
    }

    /**
     * The finished (or partly done) download of video [id], to play from the cache; null when there's none. A failed
     * download, one being deleted or one with nothing saved yet is left out: its playlist isn't on the phone, and
     * its address (with Twitch's token, from when it was started) may have run out, where a fresh one plays.
     */
    suspend fun request(id: String): DownloadRequest? {
        val index = manager.downloadIndex // the manager is made on the caller's (main) thread
        return withContext(Dispatchers.IO) {
            runCatching {
                index.getDownload(id)?.takeIf { d ->
                    d.state != Download.STATE_FAILED && d.state != Download.STATE_REMOVING &&
                        (d.state == Download.STATE_COMPLETED || d.bytesDownloaded > 0)
                }?.request
            }.getOrNull()
        }
    }

    /** For the video player: reads downloaded segments from the cache, the rest from the network (nothing written). */
    fun playbackDataSource(): DataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(restoredSound.factory(upstream, RestoredSound.PLAYING_MS))
        .setCacheWriteDataSinkFactory(null)

    /**
     * Starts saving [route] in the best quality up to [maxHeight] (the smallest there is when none fits). Null when
     * started, else why not (the video can't be played here, or its playlist didn't load).
     */
    suspend fun start(route: VideoRoute, maxHeight: Int): Throwable? = withContext(Dispatchers.IO) {
        runCatching {
            val url = resolver.video(route.id).url
            val text = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                check(r.isSuccessful) { "Playlist ${r.code}" }
                r.body.text().toByteArray()
            }
            val playlist = HlsPlaylistParser().parse(Uri.parse(url), text.inputStream()) as HlsMultivariantPlaylist
            val (index, variant) = pickVariant(playlist.variants.map { it.format.height }, maxHeight)
                ?.let { it to playlist.variants[it] } ?: error("No video qualities")
            val quality = "${variant.format.height}p"
            val request = DownloadRequest.Builder(route.id, Uri.parse(url))
                .setMimeType(MimeTypes.APPLICATION_M3U8)
                .setStreamKeys(listOf(StreamKey(0, HlsMultivariantPlaylist.GROUP_INDEX_VARIANT, index)))
                .setData(json.encodeToString(Meta.serializer(), Meta(route.copy(startSeconds = 0), quality)).toByteArray(Charsets.UTF_8))
                .build()
            withContext(Dispatchers.Main) {
                DownloadService.sendAddDownload(context, VideoDownloadService::class.java, request, true)
            }
            DebugLog.log("downloads", "Download started ($quality)")
        }.exceptionOrNull()
    }

    fun remove(id: String) {
        DownloadService.sendRemoveDownload(context, VideoDownloadService::class.java, id, false)
    }

    @kotlinx.serialization.Serializable
    private data class Meta(val route: VideoRoute, val quality: String)

    companion object {
        /** The heights offered (the gear menu's choices). */
        val HEIGHTS = listOf(360, 480, 720, 1080)

        private const val USHER_HOST = "usher.ttvnw.net"

        /** The index of the tallest of [heights] up to [maxHeight], else the smallest (audio-only, height ≤ 0, never). */
        fun pickVariant(heights: List<Int>, maxHeight: Int): Int? {
            val video = heights.withIndex().filter { it.value > 0 }
            return (video.filter { it.value <= maxHeight }.maxByOrNull { it.value } ?: video.minByOrNull { it.value })?.index
        }
    }
}

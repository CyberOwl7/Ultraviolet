package app.ultraviolet.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.ByteArrayInputStream

/**
 * Passes HLS playlists (.m3u8) through [rewrite] before the player parses them; video segments go straight
 * through. This is where Twitch's stitched-in ads are taken out (see AdBlocker).
 */
@UnstableApi
class PlaylistFilteringDataSource(
    private val upstream: DataSource,
    private val rewrite: (url: String, playlist: String) -> String,
) : DataSource {
    private var buffered: ByteArrayInputStream? = null
    private var uri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri.lastPathSegment?.endsWith(".m3u8") != true) {
            buffered = null
            return upstream.open(dataSpec).also { uri = upstream.uri }
        }
        // The master playlist the stream was just resolved with (StreamPrefetch): no second download.
        val primed = if (dataSpec.position == 0L) PrimedPlaylists.take(dataSpec.uri.toString()) else null
        val text = if (primed != null) {
            uri = dataSpec.uri
            primed
        } else {
            val bytes = try {
                upstream.open(dataSpec)
                uri = upstream.uri ?: dataSpec.uri // after redirects: relative segment URLs resolve against this
                DataSourceUtil.readToEnd(upstream)
            } finally {
                upstream.close()
            }
            String(bytes, Charsets.UTF_8)
        }
        val out = rewrite(dataSpec.uri.toString(), text).toByteArray(Charsets.UTF_8)
        buffered = ByteArrayInputStream(out)
        return out.size.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val b = buffered ?: return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        val n = b.read(buffer, offset, length)
        return if (n == -1) C.RESULT_END_OF_INPUT else n
    }

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (buffered != null) emptyMap() else upstream.responseHeaders

    override fun close() {
        if (buffered != null) {
            buffered = null
        } else {
            upstream.close()
        }
        uri = null
    }

    class Factory(private val upstream: DataSource.Factory, private val rewrite: (url: String, playlist: String) -> String) : DataSource.Factory {
        override fun createDataSource(): DataSource = PlaylistFilteringDataSource(upstream.createDataSource(), rewrite)
    }
}

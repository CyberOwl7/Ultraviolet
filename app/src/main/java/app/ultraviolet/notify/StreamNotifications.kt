package app.ultraviolet.notify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.orElse
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Makes the notifications about live streams: the streamer's picture, and the buttons of [LiveActionReceiver]. */
class StreamNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val directory: ChannelDirectory,
) {
    /** The streamers' pictures by user ID: one request for all of them. One that isn't there in time is left out. */
    suspend fun pictures(streams: List<Stream>): Map<String, Bitmap> {
        if (streams.isEmpty()) return emptyMap()
        return withTimeoutOrNull(PICTURES_WAIT_MS) {
            val users = catching { directory.users(streams.map { it.userLogin }) }.orElse { e ->
                DebugLog.warn("live-check", "Pictures not found (${e.javaClass.simpleName})")
                emptyList()
            }
            coroutineScope {
                users.map { u -> async { withTimeoutOrNull(PICTURE_WAIT_MS) { load(u.profileImageUrl) }?.let { u.id to it } } }.awaitAll().filterNotNull().toMap()
            }
        }.orEmpty()
    }

    /** See [streamNotification]; lurking needs an account. */
    fun build(channelId: String, title: String, s: Stream, picture: Bitmap?) =
        streamNotification(context, channelId, title, s, picture, canLurk = session.account != null)

    private suspend fun load(url: String): Bitmap? {
        if (url.isBlank()) return null
        val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
        val result = catching { SingletonImageLoader.get(context).execute(request) }.orElse { return null }
        return (result as? SuccessResult)?.image?.let { catching { round(it.toBitmap()) }.orElse { null } }
    }

    private companion object {
        const val PICTURE_WAIT_MS = 6_000L
        const val PICTURES_WAIT_MS = 12_000L
    }
}

/** [source]'s middle as a circle, [size] pixels across. */
internal fun round(source: Bitmap, size: Int = 192): Bitmap {
    val out = createBitmap(size, size)
    val scale = size / minOf(source.width, source.height).toFloat()
    val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate((size - source.width * scale) / 2, (size - source.height * scale) / 2) })
    }
    Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
    return out
}

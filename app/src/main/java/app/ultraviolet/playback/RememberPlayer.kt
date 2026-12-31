package app.ultraviolet.playback

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** A controller of [PlaybackService]'s player; MediaController.releaseFuture lets go of it. */
internal fun connectToPlayback(context: Context): ListenableFuture<MediaController> =
    MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()

/** Connects to [PlaybackService] while in composition. Null until connected. */
@Composable
fun rememberPlayer(): Player? {
    val context = LocalContext.current.applicationContext
    var player by remember { mutableStateOf<MediaController?>(null) }
    DisposableEffect(Unit) {
        val future = connectToPlayback(context)
        future.addListener({ player = runCatching { future.get() }.getOrNull() }, ContextCompat.getMainExecutor(context))
        onDispose {
            player = null
            MediaController.releaseFuture(future)
        }
    }
    return player
}

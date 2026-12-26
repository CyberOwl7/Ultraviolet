package app.ultraviolet.downloads

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject
import kotlin.coroutines.resume

/** The phone's own videos, in the folder Movies/Ultraviolet: gallery and file apps show what is put there, and it outlives the app. */
class ClipFiles @Inject constructor(@ApplicationContext private val context: Context) {
    /** The file couldn't be made or written: mostly no room left. */
    class NotWritten(cause: Throwable?) : IOException("Clip file not written", cause)

    /**
     * A new video called [name] with what [fill] writes; its address ([Uri.EMPTY] when Android 8 or 9 didn't say). Other apps see it once it is whole; when [fill]
     * fails or is cancelled, nothing is left behind.
     */
    suspend fun write(name: String, fill: suspend (OutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) writeToMediaStore(name, fill) else writeToFolder(name, fill)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun writeToMediaStore(name: String, fill: suspend (OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val uri = made {
            resolver.insert(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.mp4")
                    put(MediaStore.MediaColumns.MIME_TYPE, MIME)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                },
            )
        }
        try {
            made { resolver.openOutputStream(uri) }.use { fill(it) }
            made { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    /** Android 8 and 9: a file in the shared folder (the storage permission is asked for before), then shown to the gallery. */
    private suspend fun writeToFolder(name: String, fill: suspend (OutputStream) -> Unit): Uri {
        @Suppress("DEPRECATION")
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER)
        val part = made {
            folder.mkdirs()
            File.createTempFile("clip", ".part", folder)
        }
        val file: File
        try {
            made { part.outputStream() }.use { fill(it) }
            file = generateSequence(0) { it + 1 }.map { File(folder, if (it == 0) "$name.mp4" else "$name ($it).mp4") }.first { !it.exists() }
            if (!part.renameTo(file)) throw NotWritten(null)
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
        // (It is saved by now: without an answer from the scanner, only its address stays unknown.)
        return withTimeoutOrNull(SCAN_WAIT_MS) {
            suspendCancellableCoroutine { waiting: CancellableContinuation<Uri?> ->
                MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(MIME)) { _, uri -> waiting.resume(uri) }
            }
        } ?: Uri.EMPTY
    }

    /** Whether the video at [uri] is still there (not deleted, not in the trash). */
    suspend fun exists(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 }
        }.getOrNull() ?: false
    }

    private inline fun <T : Any> made(step: () -> T?): T = try {
        step() ?: throw NotWritten(null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw e as? NotWritten ?: NotWritten(e)
    }

    companion object {
        private const val SCAN_WAIT_MS = 10_000L
        const val MIME = "video/mp4"
        const val FOLDER = "Ultraviolet"
        /** Files' names have at most 255 bytes, of which Android wants some for itself while the file is written. */
        private const val MAX_NAME_BYTES = 180
        private val NOT_IN_NAMES = Regex("[\\p{Cntrl}\\p{Zl}\\p{Zp}/\\\\:*?\"<>|\\x{202A}-\\x{202E}\\x{2066}-\\x{2069}]+")

        /** What the file of a clip is called: the channel and the title, without what file names can't have; else its [id]. */
        fun nameOf(channel: String, title: String, id: String): String {
            val name = listOf(channel, title).map { clean(it) }.filter { it.isNotEmpty() }.joinToString(" - ")
            return shorten(name).trim(' ', '.').ifEmpty { shorten(clean(id)).ifEmpty { "clip" } }
        }

        private fun clean(text: String) = text.replace(NOT_IN_NAMES, " ").replace(Regex("\\s+"), " ").trim(' ', '.')

        private fun shorten(name: String): String {
            var bytes = 0
            var end = 0
            while (end < name.length) {
                val point = name.codePointAt(end)
                bytes += String(Character.toChars(point)).toByteArray().size
                if (bytes > MAX_NAME_BYTES) break
                end += Character.charCount(point)
            }
            return name.substring(0, end)
        }
    }
}

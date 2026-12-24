package app.ultraviolet.backup

import android.content.Context
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.mod.ModNotesCopy
import app.ultraviolet.storage.SafetyCopies
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Makes the phone's own copies of the app's data ([SafetyCopies]): once a day while the app runs, and when asked. */
@Singleton
class CopyKeeper @Inject constructor(
    @ApplicationContext context: Context,
    private val notes: ModNotesCopy,
    @AppScope private val scope: CoroutineScope,
) {
    val backup = PhoneBackup.of(context)

    fun start() {
        scope.launch {
            delay(START_WAIT_MS)
            while (true) {
                if (withContext(Dispatchers.IO) { backup.copies.due(System.currentTimeMillis()) }) keep(SafetyCopies.Reason.Daily)
                delay(LOOK_EVERY_MS)
            }
        }
    }

    /** A backup for the user to keep, as a file's contents, and how many parts it has. */
    suspend fun forFile(): Pair<ByteArray, Int> {
        val notes = notes.read()
        return withContext(Dispatchers.IO) {
            val out = ByteArrayOutputStream()
            val parts = backup.write(out, System.currentTimeMillis(), notes, onPhone = false)
            out.toByteArray() to parts.size
        }
    }

    /** Never fails: what comes after it (a logout) goes on without a copy. Without the notes when they can't be read now. */
    suspend fun keep(reason: SafetyCopies.Reason) {
        val notes = catching { notes.read() }.orElse { e ->
            DebugLog.warn(TAG, "Moderation notes not read (${e.javaClass.simpleName})")
            null
        }
        catching {
            withContext(Dispatchers.IO) { backup.keepCopy(reason, System.currentTimeMillis(), notes) }
            DebugLog.log(TAG, "Copy of the app's data kept on the phone ($reason)")
        }.orElse { e -> DebugLog.warn(TAG, "No copy kept (${e.javaClass.simpleName})") }
    }

    private companion object {
        const val TAG = "backup"
        /** Starting the app comes first. */
        const val START_WAIT_MS = 30_000L
        const val LOOK_EVERY_MS = 3 * 60 * 60_000L
    }
}

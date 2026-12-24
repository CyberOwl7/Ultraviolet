package app.ultraviolet.backup

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.notify.ensureNotificationChannel
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Settings › Backup & restore › Automatic backups: once a day a backup file goes into a folder the user picked, where it
 * outlives the app (and the phone, when the folder is a cloud's or is synced). Off until a folder is picked. What is
 * written and deleted there is up to [FolderCopies].
 */
@Singleton
class FolderBackups @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keeper: CopyKeeper,
    @AppScope private val scope: CoroutineScope,
) {
    private val file = SafeFile(File(context.filesDir, "backup_folder.json"))
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _state = MutableStateFlow<FolderState?>(null)
    /** Null until read. */
    val state: StateFlow<FolderState?> = _state.asStateFlow()

    fun start() {
        scope.launch {
            delay(START_WAIT_MS)
            // The worker does it with the app closed, but some phones hold such work back for days.
            while (true) {
                if (load()?.folder != null) {
                    FolderBackupWorker.schedule(context, true)
                    save(force = false)
                }
                delay(LOOK_EVERY_MS)
            }
        }
    }

    /** The state; null when it can't be read now (then nothing is written over it either). */
    suspend fun load(): FolderState? = lock.withLock { read() }

    private suspend fun read(): FolderState? = _state.value ?: withContext(Dispatchers.IO) {
        try {
            (file.read { json.decodeFromString<FolderState>(it) } ?: FolderState()).also { _state.value = it }
        } catch (e: IOException) {
            DebugLog.warn(TAG, "Backup folder not read (${e.javaClass.simpleName})")
            null
        }
    }

    private fun remember(s: FolderState) {
        file.write(json.encodeToString(FolderState.serializer(), s))
        _state.value = s
    }

    /** The user picked [folder]: the first backup goes there right away. Files already in it stay. */
    suspend fun choose(folder: Uri) {
        lock.withLock {
            val s = read() ?: return
            withContext(Dispatchers.IO) {
                context.contentResolver.takePersistableUriPermission(folder, ACCESS)
                if (s.folder != folder.toString()) {
                    s.folder?.let(::letGo)
                    val tag = s.tag.ifEmpty { newTag() }
                    remember(FolderState(folder = folder.toString(), tag = tag, number = s.number))
                }
            }
        }
        FolderBackupWorker.schedule(context, true)
        save(force = true)
    }

    /** No more backups; the files stay. */
    suspend fun turnOff() = lock.withLock {
        val s = read() ?: return@withLock
        FolderBackupWorker.schedule(context, false)
        withContext(Dispatchers.IO) {
            s.folder?.let(::letGo)
            remember(FolderState(tag = s.tag, number = s.number))
        }
    }

    private fun letGo(folder: String) {
        runCatching { context.contentResolver.releasePersistableUriPermission(folder.toUri(), ACCESS) }
    }

    /** Backs up if a day has passed since the last time (or it failed then), or with [force]. Never fails: see [state]. */
    suspend fun save(force: Boolean) = lock.withLock {
        val s = read() ?: return@withLock
        val uri = s.folder ?: return@withLock
        val now = System.currentTimeMillis()
        if (!force && !s.due(now)) return@withLock
        catching {
            withContext(Dispatchers.IO) {
                val folder = TreeFolder(context.contentResolver, uri.toUri())
                val reached = runCatching { folder.list() }
                if (reached.isFailure) {
                    DebugLog.warn(TAG, "Backup folder not reached (${reached.exceptionOrNull()?.javaClass?.simpleName})")
                    remember(s.failed(FolderState.Problem.NoFolder, now))
                } else {
                    val (bytes, parts) = keeper.forFile()
                    FolderCopies.save(folder, s, bytes, now, ::remember)
                    DebugLog.log(TAG, "Backup in the folder is up to date ($parts parts)")
                }
            }
        }.orElse { e ->
            DebugLog.warn(TAG, "No backup saved to the folder (${e.javaClass.simpleName})")
            // On from what was remembered last: an unfinished file is known there.
            withContext(Dispatchers.IO) { runCatching { remember((_state.value ?: s).failed(FolderState.Problem.NotSaved, now)) } }
        }
    }

    /** Whether to say now that backups have been failing for days; true once per time it goes wrong. */
    suspend fun tellOfProblem(now: Long): Boolean = lock.withLock {
        val s = read() ?: return@withLock false
        if (s.folder == null || s.told || s.failingSince == null || now - s.failingSince < TELL_AFTER_MS) return@withLock false
        withContext(Dispatchers.IO) { runCatching { remember(s.copy(told = true)) } }.isSuccess
    }

    /** The automatic backups in the folder, newest first, also those of other phones and earlier installs. */
    suspend fun files(): List<FolderCopies.Entry> = withContext(Dispatchers.IO) {
        val uri = _state.value?.folder ?: return@withContext emptyList()
        runCatching { TreeFolder(context.contentResolver, uri.toUri()).list() }.getOrDefault(emptyList())
            .mapNotNull { FolderCopies.parse(it) }.sortedWith(compareByDescending<FolderCopies.Entry> { it.atMs }.thenByDescending { it.number })
    }

    /** The folder's name; null when it can't be reached. */
    suspend fun folderName(): String? = withContext(Dispatchers.IO) {
        val uri = _state.value?.folder ?: return@withContext null
        runCatching { TreeFolder(context.contentResolver, uri.toUri()).name() }.getOrNull()
    }

    private fun newTag(): String = (1..6).map { TAG_CHARS.random() }.joinToString("")

    companion object {
        private const val TAG = "backup"
        private const val TAG_CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        /** After the app's start, and after CopyKeeper's daily copy. */
        private const val START_WAIT_MS = 45_000L
        private const val LOOK_EVERY_MS = 3 * 60 * 60_000L
        private const val TELL_AFTER_MS = 3 * 24 * 60 * 60_000L

        /** Whether [folder] is on the phone (or its SD card), not another app's, such as a cloud's. */
        fun onPhone(folder: String): Boolean = folder.toUri().authority == "com.android.externalstorage.documents"
    }
}

/** A folder picked with ACTION_OPEN_DOCUMENT_TREE. */
internal class TreeFolder(private val resolver: ContentResolver, private val tree: Uri) : BackupFolder {
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun list(): List<BackupFolder.Doc> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("No answer from the folder's app")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    add(BackupFolder.Doc(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), c.getString(1).orEmpty()))
                }
            }
        }
    }

    fun name(): String? = resolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    override fun create(name: String): String =
        (DocumentsContract.createDocument(resolver, root, "application/zip", name) ?: throw IOException("No file made")).toString()

    override fun write(id: String, bytes: ByteArray) =
        (resolver.openOutputStream(id.toUri(), "wt") ?: throw IOException("Not opened")).use { it.write(bytes) }

    override fun read(id: String): ByteArray? = runCatching { resolver.openInputStream(id.toUri())?.use { it.readBytes() } }.getOrNull()

    override fun delete(id: String) {
        DocumentsContract.deleteDocument(resolver, id.toUri())
    }
}

/** The daily backup to the folder while the app isn't open; looked at a few times a day, so a failed one is soon tried again. */
@HiltWorker
class FolderBackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backups: FolderBackups,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        backups.save(force = false)
        if (canPostNotifications(applicationContext) && backups.tellOfProblem(System.currentTimeMillis())) notifyOfProblem(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "folder-backup"
        private const val CHANNEL_ID = "backups"
        private const val NOTIFICATION_ID = 7310

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            wm.enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<FolderBackupWorker>(6, TimeUnit.HOURS).setInitialDelay(6, TimeUnit.HOURS).build(),
            )
        }

        private fun notifyOfProblem(context: Context) {
            ensureNotificationChannel(context, CHANNEL_ID, R.string.folder_backup_channel)
            val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val text = context.getString(R.string.folder_backup_failing_text)
            @Suppress("MissingPermission")
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.folder_backup_failing))
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(PendingIntent.getActivity(context, NOTIFICATION_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}

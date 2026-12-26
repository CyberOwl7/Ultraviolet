package app.ultraviolet.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.ParkedAccounts
import kotlinx.coroutines.runBlocking
import okio.Buffer
import java.io.File
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

/**
 * `preferencesDataStore`, for all of the app's settings files: a damaged one doesn't stop the app. Without this every
 * read of it throws, at every start, and clearing the app's data (all of it) was the only way out. See [repairedStore].
 */
fun guardedDataStore(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> = object : ReadOnlyProperty<Context, DataStore<Preferences>> {
    @Volatile private var store: DataStore<Preferences>? = null

    override fun getValue(thisRef: Context, property: KProperty<*>): DataStore<Preferences> =
        store ?: synchronized(this) { store ?: guardedDataStore(thisRef.applicationContext, name).also { store = it } }
}

/** The same for a store that one class owns; make it once. */
fun guardedDataStore(context: Context, name: String): DataStore<Preferences> = guardedDataStore(context.filesDir, name) { context.preferencesDataStoreFile(name) }

internal fun guardedDataStore(filesDir: File, name: String, file: () -> File): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = repairing(filesDir, name, file),
    produceFile = file,
)

internal fun repairing(filesDir: File, name: String, file: () -> File) = ReplaceFileCorruptionHandler { repairedStore(filesDir, name, file()) }

/**
 * What takes the place of settings file [name], which can't be read any more: the newest of the phone's copies of it
 * ([SafetyCopies]; logins aren't in them), else nothing set. The damaged file is kept aside.
 */
private fun repairedStore(filesDir: File, name: String, file: File): Preferences {
    DamagedFiles.copyAside(file)
    val entry = "datastore/${file.name}"
    val account = if (ParkedAccounts.belongsToAccount(entry)) ParkedAccounts.active(filesDir) else null
    val copy = SafetyCopies(File(filesDir, "copies")).newest(entry, account, ::readPreferences)
    DebugLog.error("storage", "Settings file $name was damaged: " + if (copy != null) "put back from the phone's last copy" else "started over")
    return copy ?: emptyPreferences()
}

/** The contents of a settings file; null when it can't be read. */
internal fun readPreferences(bytes: ByteArray): Preferences? = runCatching {
    runBlocking { PreferencesSerializer.readFrom(Buffer().write(bytes)) }
}.getOrNull()

internal fun writePreferences(prefs: Preferences): ByteArray = Buffer().also { runBlocking { PreferencesSerializer.writeTo(prefs, it) } }.readByteArray()

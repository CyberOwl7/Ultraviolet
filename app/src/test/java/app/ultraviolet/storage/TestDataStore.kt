package app.ultraviolet.storage

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * A settings file for unit tests that can be written more than once on Windows too. DataStore's usual storage sees
 * Android version 0 in a unit test and replaces the file with `File.renameTo`, which Windows refuses when the file
 * exists. Phones with Android 8 or newer (all the app runs on) replace it with `Files.move`, as Okio does here.
 */
internal fun testDataStore(file: File, corruptionHandler: ReplaceFileCorruptionHandler<Preferences>? = null): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file.absoluteFile.toOkioPath() },
        corruptionHandler = corruptionHandler,
    )

package app.ultraviolet.storage

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * Before [key] is written anew though what it holds can't be read any more (a newer version of the app wrote it, or a
 * bug did): keeps that under another name, where the write would end it.
 */
internal fun MutablePreferences.setAside(key: Preferences.Key<String>) {
    this[key]?.let { this[stringPreferencesKey(key.name + "_unreadable")] = it }
}

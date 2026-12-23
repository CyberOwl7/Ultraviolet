package app.ultraviolet.channels

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.twitch.TwitchJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

/** A list kept as JSON under [name] in [store]; empty when it is missing or can't be read. */
internal class StoredList<T>(private val store: DataStore<Preferences>, name: String, item: KSerializer<T>) {
    private val key = stringPreferencesKey(name)
    private val serializer = ListSerializer(item)

    val items: Flow<List<T>> = store.data.map { read(it) }.distinctUntilChanged()

    suspend fun edit(change: (List<T>) -> List<T>) {
        store.edit { it[key] = TwitchJson.encodeToString(serializer, change(read(it))) }
    }

    private fun read(prefs: Preferences): List<T> =
        prefs[key]?.let { runCatching { TwitchJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
}

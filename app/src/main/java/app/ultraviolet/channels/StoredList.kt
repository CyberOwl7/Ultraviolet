package app.ultraviolet.channels

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.storage.setAside
import app.ultraviolet.twitch.TwitchJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray

/**
 * A list kept as JSON under [name] in [store]; empty when it is missing. Of one that can't be read, the entries that
 * can; the first change to it keeps the whole text aside ([setAside]).
 */
internal class StoredList<T>(private val store: DataStore<Preferences>, name: String, private val item: KSerializer<T>) {
    private val key = stringPreferencesKey(name)
    private val serializer = ListSerializer(item)

    val items: Flow<List<T>> = store.data.map { read(it).first }.distinctUntilChanged()

    suspend fun edit(change: (List<T>) -> List<T>) {
        store.edit {
            val (items, whole) = read(it)
            if (!whole) it.setAside(key)
            it[key] = TwitchJson.encodeToString(serializer, change(items))
        }
    }

    /** The entries, and whether those are all there are. */
    private fun read(prefs: Preferences): Pair<List<T>, Boolean> {
        val text = prefs[key] ?: return emptyList<T>() to true
        runCatching { TwitchJson.decodeFromString(serializer, text) }.getOrNull()?.let { return it to true }
        val entries = runCatching { TwitchJson.parseToJsonElement(text).jsonArray }.getOrNull().orEmpty()
        return entries.mapNotNull { runCatching { TwitchJson.decodeFromJsonElement(item, it) }.getOrNull() } to false
    }
}

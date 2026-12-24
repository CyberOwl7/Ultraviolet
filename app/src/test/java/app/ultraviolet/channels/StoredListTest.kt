package app.ultraviolet.channels

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoredListTest {
    @get:Rule val tmp = TemporaryFolder()

    @Serializable
    private data class Item(val id: Int, val name: String)

    private val store by lazy { PreferenceDataStoreFactory.create { File(tmp.root, "list.preferences_pb") } }
    private val list by lazy { StoredList(store, "items", Item.serializer()) }
    private val key = stringPreferencesKey("items")
    private val aside = stringPreferencesKey("items_unreadable")

    @Test fun `entries that can't be read don't take the others with them`() = runBlocking<Unit> {
        val text = """[{"id":1,"name":"a"},{"id":"?","name":"b"},{"id":3,"name":"c"}]"""
        store.edit { it[key] = text }
        assertEquals(listOf(1, 3), list.items.first().map { it.id })
        list.edit { it + Item(4, "d") }
        assertEquals(listOf(1, 3, 4), list.items.first().map { it.id })
        assertEquals(text, store.data.first()[aside])
        // Whole again: what was put aside stays that.
        list.edit { it + Item(5, "e") }
        assertEquals(text, store.data.first()[aside])
    }

    @Test fun `text that is no list is kept aside, not written over`() = runBlocking<Unit> {
        store.edit { it[key] = "[{\"id\":1," }
        assertEquals(emptyList<Item>(), list.items.first())
        list.edit { it + Item(4, "d") }
        assertEquals("[{\"id\":1,", store.data.first()[aside])
    }

    @Test fun `an ordinary list has nothing aside`() = runBlocking<Unit> {
        list.edit { it + Item(1, "a") }
        list.edit { emptyList() }
        assertEquals(emptyList<Item>(), list.items.first())
        assertNull(store.data.first()[aside])
    }
}

package app.ultraviolet.session

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.storage.readPreferences
import app.ultraviolet.storage.writePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ParkedAccountsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val login = stringPreferencesKey("session")
    private val lastUser = stringPreferencesKey(ParkedAccounts.LAST_USER)
    private val token = stringPreferencesKey("token")
    private val streak = stringPreferencesKey("streak_7")
    private val notifyKept = booleanPreferencesKey("notify_kept")

    private lateinit var files: File
    private lateinit var parked: ParkedAccounts

    @Before fun setUp() {
        files = tmp.newFolder("files")
        parked = ParkedAccounts(files)
    }

    private fun file(name: String) = File(files, ParkedAccounts.storeEntry(name))

    private fun store(name: String, vararg values: Preferences.Pair<*>) {
        file(name).apply { parentFile!!.mkdirs() }.writeBytes(writePreferences(mutablePreferencesOf(*values)))
    }

    private fun read(name: String): Preferences? = file(name).takeIf { it.exists() }?.let { readPreferences(it.readBytes()) }

    private fun redeems() = File(tmp.root, "shared_prefs/stream_redeems.xml")

    /** [id] logs in and leaves some records. */
    private fun logIn(id: String) {
        store("session", login to "login-$id", lastUser to id)
        store("web_session", token to "web-$id")
        store("watch_streaks", streak to "streak-$id", notifyKept to true)
        File(files, "watch_time.json").writeText("time-$id")
        redeems().apply { parentFile!!.mkdirs() }.writeText("redeems-$id")
    }

    private fun assertInUse(id: String) {
        assertEquals(id, ParkedAccounts.active(files))
        assertEquals("login-$id", read("session")!![login])
        assertEquals("web-$id", read("web_session")!![token])
        assertEquals("streak-$id", read("watch_streaks")!![streak])
        assertEquals("time-$id", File(files, "watch_time.json").readText())
        assertEquals("redeems-$id", redeems().readText())
    }

    private fun switchTo(id: String?): ParkedAccounts.Outcome {
        parked.request(id)
        return parked.atStart()
    }

    /** Two accounts, the second one in use. */
    private fun two() {
        logIn("1")
        switchTo(null)
        logIn("2")
    }

    @Test fun `an ordinary start changes nothing`() {
        logIn("1")
        assertEquals(ParkedAccounts.Outcome.Nothing, parked.atStart())
        assertInUse("1")
        assertTrue(parked.ids().isEmpty())
    }

    @Test fun `adding an account parks the one in use`() {
        logIn("1")
        store("playback", token to "a setting")
        assertEquals(ParkedAccounts.Outcome.Switched, switchTo(null))
        assertEquals(listOf("1"), parked.ids())
        assertNull(ParkedAccounts.active(files))
        assertNull(read("session"))
        assertNull(read("web_session"))
        assertFalse(File(files, "watch_time.json").exists())
        assertFalse(redeems().exists())
        // Settings stay, also those kept among an account's records.
        assertEquals("a setting", read("playback")!![token])
        assertEquals(true, read("watch_streaks")!![notifyKept])
        assertNull(read("watch_streaks")!![streak])
    }

    @Test fun `switching there and back gives each account its own`() {
        two()
        assertEquals(ParkedAccounts.Outcome.Switched, switchTo("1"))
        assertInUse("1")
        assertEquals(listOf("2"), parked.ids())
        switchTo("2")
        assertInUse("2")
        assertEquals(listOf("1"), parked.ids())
        assertEquals(ParkedAccounts.Outcome.Nothing, parked.atStart())
    }

    @Test fun `a setting changed with one account holds for the other`() {
        two()
        store("watch_streaks", streak to "streak-2", notifyKept to false)
        switchTo("1")
        assertEquals(false, read("watch_streaks")!![notifyKept])
        assertEquals("streak-1", read("watch_streaks")!![streak])
    }

    @Test fun `an account whose login is over keeps its records`() {
        two()
        store("session", lastUser to "2", booleanPreferencesKey(ParkedAccounts.GUEST) to true)
        switchTo("1")
        assertInUse("1")
        assertNull(parked.store("2", ParkedAccounts.SESSION)!![login])
        switchTo("2")
        assertEquals("streak-2", read("watch_streaks")!![streak])
        // Back on the login screen, not in the app without an account.
        assertNull(read("session")!![booleanPreferencesKey(ParkedAccounts.GUEST)])
    }

    @Test fun `logging in anew with a parked account brings its records back and keeps the new login`() {
        logIn("1")
        store("tv_session", token to "tv-1")
        switchTo(null)
        store("session", login to "new login", lastUser to "1")
        store("web_session", token to "new web")
        store("watch_streaks", notifyKept to false)
        assertEquals(ParkedAccounts.Outcome.Switched, parked.atStart())
        assertEquals("new login", read("session")!![login])
        assertEquals("new web", read("web_session")!![token])
        assertEquals("tv-1", read("tv_session")!![token])
        assertEquals("streak-1", read("watch_streaks")!![streak])
        assertEquals(false, read("watch_streaks")!![notifyKept])
        assertEquals("time-1", File(files, "watch_time.json").readText())
        assertTrue(parked.ids().isEmpty())
    }

    @Test fun `cut short while files move into place, it goes on at the next start`() {
        two()
        parked.request("1")
        // As left behind: everything prepared, the session moved already, the streaks not yet, the rest to be removed.
        val accounts = File(files, "accounts")
        File(accounts, "2/datastore").mkdirs()
        file("session").copyTo(File(accounts, "2/datastore/session.preferences_pb"))
        store("session", login to "login-1", lastUser to "1")
        val ready = File(accounts, "ready/datastore/watch_streaks.preferences_pb")
        ready.parentFile!!.mkdirs()
        ready.writeBytes(writePreferences(mutablePreferencesOf(streak to "streak-1")))
        File(accounts, "switch.json").writeText(
            """{"to":"1","ready":true,"place":["datastore/session.preferences_pb","datastore/watch_streaks.preferences_pb"],"remove":["watch_time.json"]}""",
        )
        assertEquals(ParkedAccounts.Outcome.Switched, parked.atStart())
        assertEquals("login-1", read("session")!![login])
        assertEquals("streak-1", read("watch_streaks")!![streak])
        assertFalse(File(files, "watch_time.json").exists())
        assertEquals(listOf("2"), parked.ids())
        assertEquals(ParkedAccounts.Outcome.Nothing, parked.atStart())
    }

    @Test fun `cut short while copying, it starts over`() {
        two()
        parked.request("1")
        File(files, "accounts/leaving/datastore").mkdirs()
        File(files, "accounts/leaving/datastore/session.preferences_pb").writeText("half")
        File(files, "accounts/ready").mkdirs()
        assertEquals(ParkedAccounts.Outcome.Switched, parked.atStart())
        assertInUse("1")
        switchTo("2")
        assertInUse("2")
    }

    @Test fun `an account that isn't there changes nothing`() {
        two()
        assertEquals(ParkedAccounts.Outcome.Failed, switchTo("3"))
        assertInUse("2")
        assertEquals(listOf("1"), parked.ids())
        assertEquals(ParkedAccounts.Outcome.Nothing, parked.atStart())
    }

    @Test fun `a switch that fails halfway changes nothing`() {
        two()
        logIn("not an ID") // found out after everything was copied
        assertEquals(ParkedAccounts.Outcome.Failed, switchTo("1"))
        assertInUse("not an ID")
        assertEquals(listOf("1"), File(files, "accounts").list()!!.toList())
    }

    /** The first account logged in anew, but its records couldn't be brought back: they are still parked. */
    private fun recordsStillParked() {
        two()
        store("session", login to "login-1", lastUser to "1")
        store("web_session", token to "web-1")
        store("watch_streaks", notifyKept to true)
        File(files, "watch_time.json").delete()
        redeems().delete()
    }

    @Test fun `records still parked come back before their account is left`() {
        recordsStillParked()
        assertEquals(ParkedAccounts.Outcome.Switched, switchTo(null))
        assertNull(ParkedAccounts.active(files))
        assertEquals("streak-1", readPreferences(File(files, "accounts/1/datastore/watch_streaks.preferences_pb").readBytes())!![streak])
        assertEquals("time-1", File(files, "accounts/1/watch_time.json").readText())
        switchTo("1")
        assertInUse("1")
    }

    @Test fun `records still parked outlive a switch that fails`() {
        recordsStillParked()
        assertEquals(ParkedAccounts.Outcome.Failed, switchTo("3"))
        assertInUse("1")
        assertTrue(parked.ids().isEmpty())
    }

    @Test fun `cut short after the copy was made, the copy isn't taken for older records`() {
        two()
        parked.request("1")
        File(files, "accounts/2/datastore").mkdirs()
        File(files, "accounts/2/datastore/watch_streaks.preferences_pb").writeBytes(writePreferences(mutablePreferencesOf(streak to "from the copy")))
        File(files, "accounts/switch.json").writeText("""{"to":"1","copied":true}""")
        assertEquals(ParkedAccounts.Outcome.Switched, parked.atStart())
        assertInUse("1")
        switchTo("2")
        assertInUse("2")
    }

    @Test fun `a store that can't be read is parked as it is`() {
        two()
        file("network").writeText("damaged")
        switchTo("1")
        assertNull(read("network"))
        switchTo("2")
        assertEquals("damaged", file("network").readText())
    }

    @Test fun `removed and edited while parked`() {
        two()
        parked.edit("1", ParkedAccounts.SESSION) { it.remove(login) }
        assertNull(parked.store("1", ParkedAccounts.SESSION)!![login])
        assertEquals("1", parked.store("1", ParkedAccounts.SESSION)!![lastUser])
        parked.delete("1")
        assertTrue(parked.ids().isEmpty())
        parked.delete("../datastore")
        assertInUse("2")
    }
}

package app.ultraviolet.background

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class SafeScopesTest {
    @Test fun `a job that fails ends alone and doesn't reach the thread`() = runBlocking {
        val reached = ArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> synchronized(reached) { reached += e } }
        try {
            val scope = safeScope(Dispatchers.Default)
            scope.launch { throw IOException("No space left on device") }.join()
            assertTrue(scope.isActive)
            var ran = false
            scope.launch { ran = true }.join()
            assertTrue(ran)
            assertEquals(emptyList<Throwable>(), synchronized(reached) { reached.toList() })
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    /** A view model with the library's own scope closes the app when one of its jobs fails. */
    @Test fun `every view model has the safe scope`() {
        val sources = File("src/main/java/app/ultraviolet").walk().filter { it.extension == "kt" }.map { it to it.readText() }.toList()
        assertTrue(sources.count { "ViewModel(screenScope())" in it.second } > 50)
        assertEquals(emptyList<String>(), sources.filter { Regex(""":\s*ViewModel\(\)""") in it.second }.map { it.first.name })
    }
}

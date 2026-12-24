package app.ultraviolet.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A small text file the app keeps and can't get back from anywhere else. Written whole into a second file that then
 * takes its place, on the disk before it does: neither the app being closed nor the phone losing power halfway leaves
 * a broken or empty one. The version before stays next to it (`.bak`) and is read when the file itself can't be.
 * Plain JVM file work, safe to call from any thread.
 */
class SafeFile(private val file: File) {
    private val previous = File(file.path + ".bak")
    private val fresh = File(file.path + ".tmp")

    /**
     * The content as [parse] makes it; null when there is none. A version [parse] throws on goes to [DamagedFiles];
     * with nothing left to read, [lost] may know better than null.
     * An IOException means there may well be something, only not readable now: don't write over it then.
     */
    fun <T : Any> read(lost: () -> T? = { null }, parse: (String) -> T): T? = synchronized(lock) {
        var damaged = false
        for (f in listOf(file, previous)) {
            if (!f.exists()) continue
            val text = f.readText()
            runCatching { parse(text) }.getOrNull()?.let { return it }
            // Out of the way as well: the next write would otherwise keep it as the version before, over the good one.
            DamagedFiles.moveAside(f)
            damaged = true
        }
        if (damaged) lost() else null
    }

    /** [read] for what can be done without: when the file can't be read now it is set aside, and writing goes on. */
    fun <T : Any> readOrSetAside(parse: (String) -> T): T? = synchronized(lock) {
        try {
            read(parse = parse)
        } catch (_: IOException) {
            DamagedFiles.moveAside(file)
            null
        }
    }

    /** [keepPrevious] false: what was in the file is gone afterwards (an account's data at its logout). */
    fun write(text: String, keepPrevious: Boolean = true) = synchronized(lock) {
        writeWhole(fresh, text.toByteArray())
        if (keepPrevious && file.exists()) replace(file, previous)
        replace(fresh, file)
        if (!keepPrevious) {
            previous.delete()
            DamagedFiles.delete(file)
        }
    }

    fun delete() = synchronized(lock) {
        listOf(file, previous, fresh).forEach { it.delete() }
        DamagedFiles.delete(file)
    }

    companion object {
        /** One for all: two of these can be for the same file. */
        private val lock = Any()

        /** Writes [bytes] to [target] and waits until they are on the disk. */
        fun writeWhole(target: File, bytes: ByteArray) = FileOutputStream(target).use {
            it.write(bytes)
            it.fd.sync()
        }

        /** [from] takes the place of [to], in one step (both in the app's storage). */
        fun replace(from: File, to: File) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}

/**
 * Files that couldn't be read any more, kept in a `damaged` folder next to them instead of being written over: whatever
 * is still in one can be looked at. The newest [KEEP] of each.
 */
object DamagedFiles {
    private const val KEEP = 2
    private const val FOLDER = "damaged"

    fun moveAside(file: File) = aside(file) { SafeFile.replace(file, it) }

    /** For a file its owner replaces itself. */
    fun copyAside(file: File) = aside(file) { file.copyTo(it) }

    /** Every one kept of [file], and of its `.bak`. */
    fun delete(file: File) {
        File(file.parentFile, FOLDER).listFiles().orEmpty()
            .filter { it.name.substringBeforeLast('.').removeSuffix(".bak") == file.name }.forEach { it.delete() }
    }

    /** Every one kept of the files in [folder]. */
    fun deleteAll(folder: File) {
        File(folder, FOLDER).deleteRecursively()
    }

    private fun aside(file: File, put: (File) -> Unit) {
        runCatching {
            if (!file.exists()) return
            val dir = File(file.parentFile, FOLDER).apply { mkdirs() }
            fun number(f: File) = f.name.substringAfterLast('.').toIntOrNull() ?: 0
            val earlier = dir.listFiles().orEmpty().filter { it.name.substringBeforeLast('.') == file.name }.sortedByDescending(::number)
            earlier.drop(KEEP - 1).forEach { it.delete() }
            put(File(dir, "${file.name}.${(earlier.firstOrNull()?.let(::number) ?: 0) + 1}"))
        }
    }
}

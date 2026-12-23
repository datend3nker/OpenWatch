package tech.mmarca.openwatch.devices.huawei

import java.io.File
import java.io.IOException
import java.time.Instant

/**
 * [HuaweiLog]'s lines on storage, so a restart or a crash does not take with it what led to it:
 * one line of text each, the time in milliseconds and the line, appended as they come. The file
 * is cut back to the newest [capacity] lines when it is read and each time it holds twice that.
 *
 * Not safe for two threads: [HuaweiLog] calls it from its one writer thread. A file that cannot
 * be read or written is a log kept in memory only, as before; nothing fails for it.
 */
internal class HuaweiLogFile(private val file: File, private val capacity: Int) {
    private var held = 0

    /** The newest [capacity] lines an earlier process left, oldest first, with the file cut back to them. */
    fun read(): List<Pair<Instant, String>> {
        val lines = try {
            if (file.isFile) file.readLines() else emptyList()
        } catch (_: IOException) {
            emptyList()
        }
        val kept = lines.mapNotNull(::parse).takeLast(capacity)
        if (kept.size < lines.size) rewrite(kept)
        held = kept.size
        return kept
    }

    fun append(at: Instant, line: String) {
        try {
            file.appendText(format(at, line) + "\n")
            held++
            if (held >= capacity * 2) {
                val kept = file.readLines().mapNotNull(::parse).takeLast(capacity)
                rewrite(kept)
                held = kept.size
            }
        } catch (_: IOException) {
            // Storage full or gone: the line stays in memory.
        }
    }

    /** Through a second file and a rename, so a process that ends part-way leaves the old lines whole. */
    private fun rewrite(lines: List<Pair<Instant, String>>) {
        try {
            val next = File(file.parentFile, file.name + ".next")
            next.writeText(lines.joinToString("") { (at, line) -> format(at, line) + "\n" })
            if (!next.renameTo(file)) next.delete()
        } catch (_: IOException) {
            // The longer file stays, and is cut back at the next read.
        }
    }

    private fun format(at: Instant, line: String): String = "${at.toEpochMilli()} $line"

    private fun parse(text: String): Pair<Instant, String>? {
        val space = text.indexOf(' ')
        val millis = text.take(maxOf(space, 0)).toLongOrNull() ?: return null
        return Instant.ofEpochMilli(millis) to text.substring(space + 1)
    }
}

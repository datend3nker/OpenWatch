package tech.mmarca.openwatch.wear

import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * A debug aid for tuning the pulse-wave extraction offline: each completed raw PPG window as `ppg-<epoch>.csv` in the
 * debug protocol's folder (`files/debug`), the last [KEEP] of them. A debuggable build only ([DebugProtocol.dumpPpgWindow]
 * is never called with a folder otherwise, and [removeAll] clears what an older build left). The file never leaves the
 * watch except through adb (`adb exec-out run-as <package> cat files/debug/ppg-<epoch>.csv`).
 *
 * Two comment lines (`# outcome=…`, `# motion=…`), the header `t_ms,value`, then a line a sample as the sensor delivered it.
 */
internal object PpgDump {
    const val KEEP = 20
    const val HEADER = "t_ms,value"
    private const val PREFIX = "ppg-"
    private const val SUFFIX = ".csv"

    /** Writes the window under [epochMillis]'s name and drops all but the last [KEEP]. Failures are the caller's to log. */
    @Throws(IOException::class)
    fun write(dir: File, epochMillis: Long, times: DoubleArray, values: DoubleArray, motionLevel: Double?, outcome: String) {
        require(times.size == values.size)
        dir.mkdirs()
        val text = StringBuilder()
        text.append("# outcome=").append(outcome).append('\n')
        text.append("# motion=").append(motionLevel?.let { String.format(Locale.US, "%.6f", it) } ?: "none").append('\n')
        text.append(HEADER).append('\n')
        for (i in times.indices) {
            text.append(String.format(Locale.US, "%.3f", times[i])).append(',')
                .append(String.format(Locale.US, "%.1f", values[i])).append('\n')
        }
        File(dir, "$PREFIX$epochMillis$SUFFIX").writeText(text.toString())
        files(dir).dropLast(KEEP).forEach { it.delete() }
    }

    /** Deletes every dump in [dir]: what a release build does with one left by a debug build. */
    fun removeAll(dir: File) {
        files(dir).forEach { it.delete() }
    }

    private fun files(dir: File): List<File> = (dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) } ?: emptyArray())
        .sortedWith(compareBy({ it.name.length }, { it.name }))
}

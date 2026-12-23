package tech.mmarca.openwatch.devices.huawei

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import tech.mmarca.openwatch.devices.core.DeviceLog

/**
 * The family's log. Each line goes to logcat in a debuggable build ([DeviceLog]) and, in every
 * build, to [lines]: what the bands' links, pairings and syncs did, message by message, which a
 * band's screen shows as its sync details and a failed pairing shows too, for the wearer to copy
 * or share. A release build writes no log, so this is what a report of a band can carry.
 *
 * So a line holds counts, codes, states, model and software names and class names, never a
 * reading, a name of the wearer's or the band's, an address or an account; an address that a
 * platform message carries in all the same is masked. Every band's lines are in the one list,
 * the newest [CAPACITY].
 *
 * Once [keepIn] has named a file, the lines are kept there too ([HuaweiLogFile]), in the app's
 * own storage, and those an earlier process left come back: a crash or a restart is when the
 * lines before it are wanted. Writing is on a thread of its own, never the caller's.
 */
object HuaweiLog {
    const val CAPACITY: Int = 2_000

    private val debug = DeviceLog("Huawei")
    private val entries = ArrayDeque<Entry>()
    private var written = 0L

    /** Where the lines are kept; null until [keepIn]'s read has ended. Under the list's lock, as the list. */
    private var store: HuaweiLogFile? = null
    private var keeping = false
    private val writer: ExecutorService = Executors.newSingleThreadExecutor { task -> Thread(task, "huawei-log").apply { isDaemon = true } }

    fun log(message: String) {
        debug.log(message)
        val line = Address.replace(message, "[address]").replace('\n', ' ')
        synchronized(entries) {
            val entry = Entry(++written, Instant.now(), line)
            entries.addLast(entry)
            while (entries.size > CAPACITY) entries.removeFirst()
            // Handed over in the order written; a line before the file is read waits in the list.
            store?.let { kept -> writer.execute { kept.append(entry.at, entry.line) } }
        }
    }

    /**
     * Keeps the lines in [file] from now on, and puts those an earlier process left there before
     * this one's. Once per process; a later call does nothing.
     */
    fun keepIn(file: File) {
        synchronized(entries) {
            if (keeping) return
            keeping = true
        }
        writer.execute {
            val kept = HuaweiLogFile(file, CAPACITY)
            val earlier = kept.read()
            val current = synchronized(entries) {
                val current = entries.toList()
                entries.clear()
                // An earlier process's lines are before every mark of this one.
                earlier.forEach { (at, line) -> entries.addLast(Entry(EARLIER, at, line)) }
                entries.addAll(current)
                while (entries.size > CAPACITY) entries.removeFirst()
                store = kept
                current
            }
            // This process's lines so far, before any written from now on: those wait for this thread.
            current.forEach { entry -> kept.append(entry.at, entry.line) }
        }
        log("app started")
    }

    /** Where the list stands now: [lines] given it says only what came after. */
    fun mark(): Long = synchronized(entries) { written }

    /** The lines kept, oldest first, after [since] when given, each with the day and time it was written in [zone]. */
    fun lines(since: Long = EARLIER - 1, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val format = Stamp.withZone(zone)
        return synchronized(entries) { entries.filter { it.number > since } }.map { "${format.format(it.at)} ${it.line}" }
    }

    /** Waits until every line handed over so far is on storage: for a test, which reads the file. */
    internal fun awaitWritten() {
        writer.submit { }.get()
    }

    private class Entry(val number: Long, val at: Instant, val line: String)

    /** The number of a line an earlier process wrote. */
    private const val EARLIER = 0L

    private val Stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private val Address = Regex("""(?i)\b[0-9a-f]{2}(?::[0-9a-f]{2}){5}\b""")
}

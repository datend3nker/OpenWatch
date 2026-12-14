package tech.mmarca.openwatch.devices.garmin

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What a sync and a held link did with one watch, as lines a wearer can copy and send: the
 * steps of the file protocol with their counts, type codes and file indexes, and when each
 * happened. In memory only, the newest [capacity] lines.
 *
 * A line never holds a file's date or size, a name, an address or a value, nor an exception's
 * text, so it can leave the phone as it is. [GarminLog] says more and stays in a debug build.
 */
public class GarminSyncTrace(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val now: () -> Instant = Instant::now,
) {
    private val entries = ArrayDeque<Pair<Instant, String>>()

    /** Adds [line], said by [source]: `sync` for a sync's own link, `held` for the held one. */
    public fun add(source: String, line: String) {
        synchronized(entries) {
            entries.addLast(now() to "$source $line")
            while (entries.size > capacity) entries.removeFirst()
        }
    }

    /** The lines, oldest first, each with the day and time it was added in [zone]. */
    public fun lines(zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val format = Stamp.withZone(zone)
        return synchronized(entries) { entries.toList() }.map { (at, line) -> "${format.format(at)} $line" }
    }

    public companion object {
        public const val DEFAULT_CAPACITY: Int = 300

        /** A sync's own link. */
        public const val SYNC: String = "sync"

        /** The link held for notifications, which also pulls what the watch announces. */
        public const val HELD: String = "held"

        private val Stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.ROOT)

        /** The most entries one listing line names; a first sync of an old watch lists hundreds. */
        private const val MAX_LISTED = 60

        /** The archive bit of a directory record's flags: the watch was told the file is synced. */
        private const val ARCHIVED = 0x10

        /** A file as its type codes and index: `128/4#208`. */
        public fun code(entry: GarminDirectoryEntry): String =
            "${entry.type.dataType}/${entry.type.subType}#${entry.fileIndex}"

        /** The watch saying what it holds: the kind of sync, the categories, and what the phone was doing. */
        public fun announced(message: GarminSynchronization, state: String): String =
            "announced type=${message.syncType} bits=${message.setBits} wanted=${message.shouldProceed} while=$state"

        /**
         * A listing as one line: how many records, which entries are [fresh] and which the phone
         * holds, which the watch has marked synced, and the type codes this app does not pull.
         */
        public fun listing(listing: GarminDirectoryListing, fresh: Collection<GarminDirectoryEntry>): String {
            val named = listing.entries.take(MAX_LISTED).joinToString(", ") { entry ->
                val state = if (fresh.any { it === entry }) "new" else "held"
                val archived = if (entry.fileFlags and ARCHIVED != 0) " synced" else ""
                "${code(entry)} $state$archived"
            }
            val more = (listing.entries.size - MAX_LISTED).takeIf { it > 0 }?.let { ", +$it more" }.orEmpty()
            return "listing records=${listing.totalRecords} new=${fresh.size} [$named$more] " +
                "notPulled=[${listing.skipped.joinToString(", ")}]"
        }

        /**
         * Why a sync or a transfer ended early, as one of a few fixed words. The reason itself
         * can be an exception's text or the platform's, which a trace never holds.
         */
        public fun reason(text: String?): String = when {
            text == null -> "ended"
            text.startsWith("Garmin filter response") -> "filter-timeout"
            text.startsWith("Garmin directory response") -> "directory-timeout"
            text.startsWith("Garmin download response") -> "download-timeout"
            text.startsWith("Garmin file sync timed out") -> "sync-timeout"
            text.startsWith("Garmin ") && text.contains("transfer stalled") -> "transfer-stalled"
            text == "link closed" -> "link-closed"
            text == "handshake failed" -> "handshake-failed"
            text.startsWith("Watch did not complete the Garmin handshake") -> "handshake-timeout"
            else -> "other"
        }
    }
}

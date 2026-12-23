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

        /** A FileSync file as the sub-type its name spells, `4` for `FIT_TYPE_4`; `?` for any other name. */
        public fun code(file: GarminFileSyncProtocol.RemoteFile): String =
            file.typeName.removePrefix("FIT_TYPE_").takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: "?"

        /** The watch's own FileSync notice: the types of the files it added, or the wearer's sync button. */
        public fun notice(notice: GarminFileSyncProtocol.Notice, state: String): String = when (notice) {
            is GarminFileSyncProtocol.Notice.Added -> {
                val types = notice.files.take(MAX_LISTED).joinToString(", ") { code(it) }
                "announced new-files items=${notice.files.size} [$types] while=$state"
            }
            GarminFileSyncProtocol.Notice.SyncButton -> "announced sync-button while=$state"
        }

        /**
         * A FileSync listing as one line: each type with what its files are to this phone, and
         * how many of them when more than one, so a long listing hides none.
         */
        public fun fileSyncListing(
            listed: List<Pair<GarminFileSyncProtocol.RemoteFile, GarminFileSyncTransfer.Verdict>>,
        ): String {
            val named = counted(listed.map { (file, verdict) -> "${code(file)} ${verdict.name.lowercase(Locale.ROOT)}" })
            val fresh = listed.count { it.second == GarminFileSyncTransfer.Verdict.NEW }
            return "file-sync listing files=${listed.size} new=$fresh [$named]"
        }

        /**
         * The whole directory as one line: the workouts [taken], how many workouts the phone
         * holds and how many are from before the watch was added, then every type with how many
         * files it has and how many the watch has marked synced.
         */
        public fun wholeListing(
            listing: GarminDirectoryListing,
            taken: List<GarminDirectoryEntry>,
            workoutsHeld: Int,
            workoutsOlder: Int,
        ): String {
            val named = taken.take(MAX_LISTED).joinToString(", ") { code(it) }
            val more = (taken.size - MAX_LISTED).takeIf { it > 0 }?.let { ", +$it more" }.orEmpty()
            val types = listing.entries.groupBy { it.type }.entries.joinToString(", ") { (type, entries) ->
                val synced = entries.count { it.fileFlags and ARCHIVED != 0 }
                "${type.dataType}/${type.subType} n=${entries.size} synced=$synced"
            }
            // A skipped record is `index:type`; the type alone, counted.
            val others = counted(listing.skipped.map { it.substringAfter(':') })
            return "listing all records=${listing.totalRecords} take=${taken.size} [$named$more] " +
                "workouts held=$workoutsHeld older=$workoutsOlder types=[$types] notPulled=[$others]"
        }

        /** [labels] in the order they first appear, each once, with its count when it comes more than once. */
        private fun counted(labels: List<String>): String =
            labels.groupingBy { it }.eachCount().entries.joinToString(", ") { (label, count) ->
                if (count > 1) "$label x$count" else label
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

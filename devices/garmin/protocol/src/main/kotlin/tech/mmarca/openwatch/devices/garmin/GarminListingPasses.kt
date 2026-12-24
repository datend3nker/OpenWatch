package tech.mmarca.openwatch.devices.garmin

import java.time.Instant

/**
 * A sync's listing passes. The watch may announce data while a pass is running: after a
 * workout it recorded away from the phone, seconds into the link. The listing already read may
 * not hold that file, so the sync lists once more when the pass ends, and never over a
 * transfer in flight.
 *
 * It also remembers what earlier passes queued, so a second listing fetches no file twice: the
 * set of keys a session starts with is from before it, and a file with no key has none at all.
 *
 * Last comes one pass over the whole directory. A listing holds only what the watch counts as
 * new, so the sync asks for every file the watch holds and takes the workouts recorded since
 * [wholeSince] that the phone does not hold, whatever the watch's flag says. Older ones are
 * the business of whatever app had the watch before.
 *
 * It was written for a Fenix 6X whose workouts recorded away from the phone never came (#144).
 * The cause was elsewhere: with a Wi-Fi network saved the watch uploads such a workout to
 * Garmin itself and marks it synced, and its whole directory held the same four records as
 * its listing of new files. So the pass has found nothing on the one watch it was seen on.
 */
internal class GarminListingPasses(
    /** The most extra passes one sync makes. A watch that announces after every listing must not loop it. */
    private val maxExtraPasses: Int = 2,
    /** When the watch was added. Null never reads the whole directory. */
    private val wholeSince: Instant? = null,
) {
    private val queued = HashSet<String>()
    private var extraPasses = 0
    private var wholeTaken = false

    /** Whether the watch announced data during the pass that is running. */
    var announcedDuringPass: Boolean = false
        private set

    /** The listing being asked for or read is the whole directory. Set by whoever starts a listing. */
    var listingAll: Boolean = false

    /** The entries of a listing that [held] does not hold and no earlier pass queued. They count as queued from here. */
    fun fresh(entries: List<GarminDirectoryEntry>, held: Set<String>): List<GarminDirectoryEntry> =
        entries.filter { entry ->
            val key = entry.dedupKey
            (key == null || key !in held) && queued.add(entry.passKey)
        }

    /**
     * What to fetch from [listing], noted as the listing it is: the new files of a listing of
     * new files, the missed workouts of the whole directory.
     */
    fun take(listing: GarminDirectoryListing, held: Set<String>, note: (String) -> Unit): List<GarminDirectoryEntry> {
        if (!listingAll) return fresh(listing.entries, held).also { note(GarminSyncTrace.listing(listing, it)) }
        val since = wholeSince ?: return emptyList()
        // A workout with no key cannot be told from one already fetched, and would come every sync.
        val keyed = listing.entries.filter { it.type == GarminFileType.ACTIVITY && it.dedupKey != null }
        val unheld = keyed.filter { it.dedupKey !in held }
        val recent = unheld.filter { it.fileDate?.isBefore(since) == false }
        val missed = recent.filter { queued.add(it.passKey) }
        note(
            GarminSyncTrace.wholeListing(
                listing = listing,
                taken = missed,
                workoutsHeld = keyed.size - unheld.size,
                workoutsOlder = unheld.size - recent.size,
            ),
        )
        return missed
    }

    /** Counts [entry] as queued. False when a pass already did. */
    fun queue(entry: GarminDirectoryEntry): Boolean = queued.add(entry.passKey)

    /** The watch announced data while a pass was listing or downloading. */
    fun announced() {
        announcedDuringPass = true
    }

    /** Whether the pass that just ended is followed by another. Clears the announcement either way. */
    fun takeExtraPass(): Boolean {
        if (!announcedDuringPass) return false
        announcedDuringPass = false
        if (extraPasses >= maxExtraPasses) return false
        extraPasses += 1
        return true
    }

    /** Whether the whole directory is read now: once a sync, when its listings of new files have ended. */
    fun takeWholePass(): Boolean {
        if (wholeSince == null || wholeTaken) return false
        wholeTaken = true
        return true
    }

    /** What tells one listed file from another inside a session; the flags change when a file is archived. */
    private val GarminDirectoryEntry.passKey: String
        get() = "${type.dataType}/${type.subType}/$fileIndex/$fileNumber/$fileSize/${fileDate?.epochSecond}"
}

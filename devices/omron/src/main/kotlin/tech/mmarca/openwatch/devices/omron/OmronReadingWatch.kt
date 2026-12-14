package tech.mmarca.openwatch.devices.omron

import dagger.Lazy
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.DeviceLog
import tech.mmarca.openwatch.devices.core.sync.WatchAutoSyncScheduler
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** A monitor's advertisement as the scan delivered it: who sent it, and its manufacturer data without the company id. */
class OmronHeard(val address: String, val data: ByteArray)

/**
 * Has a paired monitor's new reading start a sync. A monitor advertises all the time, and its
 * advertisement counts its readings ([OmronAdvertisement.readingCounter]), so the phone's
 * Bluetooth chip is given, for each monitor, what to wait for: any count but the one accounted
 * for ([OmronStore.counter]). Nothing wakes while the monitor repeats what the phone knows.
 *
 * When the count moves, the system starts [OmronReadingReceiver]; the monitor gets a background
 * sync of its own ([announce]) and is not listened for until that sync ends. A sync that read
 * the monitor accounts for the count ([onRead]) and listens for the next. One that failed
 * accounts for nothing, and the monitor is listened for again at the next process start, the
 * next sync that reads it, or the worker's next pass ([OmronReadingScan.keepUp]): the same
 * count is then heard again, and the sync tried again.
 *
 * The count is the low byte of the newest reading's number on the one monitor it was read
 * from. Should a monitor count otherwise, the sync it starts finds nothing newer, and the
 * count it was started for is taken as accounted for: one sync too many, never a second.
 *
 * Not listened for: a monitor switched off in the app, one whose own switch for this is off
 * ([setAutomatic]), one whose count is not known (paired before its advertisement was read for
 * it, and never synced), and one that refused its key: it must be paired again, and dialling it
 * for every reading would only be refused again.
 *
 * There is no schedule beside this (the family has no `SCHEDULED_SYNC`): a monitor is read when
 * it takes a reading, or when its screen's button is tapped.
 */
@Singleton
class OmronReadingWatch(
    private val registry: DeviceRegistry,
    private val store: OmronStore,
    private val scan: OmronReadingScan,
    private val announce: (deviceId: String) -> Unit,
) {

    // Lazy: the scheduler takes the sync ports, and this family's sync port takes this watch.
    @Inject
    constructor(
        registry: DeviceRegistry,
        store: OmronStore,
        scan: OmronReadingScan,
        scheduler: Lazy<WatchAutoSyncScheduler>,
    ) : this(registry, store, scan, { deviceId -> scheduler.get().syncAnnounced(deviceId) })

    private val log = DeviceLog("Omron")

    /** The monitors a sync was started for and has not ended, by id, with the count that started it. */
    private val awaited = mutableMapOf<String, Int>()

    /**
     * Listens for every monitor that can be, in place of what was listened for: at each process
     * start, after a pairing, a removal or a sync, and from the worker. Never throws.
     */
    @Synchronized
    fun listen() {
        val monitors = monitors()
        val filters = monitors.filter { it.device.id !in awaited }.flatMap { it.filters }
        val scanning = scan.listen(filters)
        scan.keepUp(monitors.isNotEmpty())
        log.log("listening for ${filters.size / FILTERS_EACH} of ${monitors.size} monitor(s): ${scanning?.name ?: "off"}")
    }

    /**
     * What the scan delivered. A monitor whose count left the one accounted for gets its sync
     * and is taken out of what is listened for. A monitor waited on goes on saying so until its
     * sync has read it, and asks for nothing more; the scan is left as it is then, since the
     * system refuses an app that starts scans many times a minute. Anything else is the system
     * listening for what is no longer wanted (a monitor switched off since), and is put right.
     */
    @Synchronized
    fun onHeard(heard: List<OmronHeard>) {
        val moved = monitors().filter { it.device.id !in awaited }.mapNotNull { monitor ->
            val advertisement = heard.lastOrNull { said -> monitor.filters.any { it.matches(said.address, said.data) } }
            // What passes a filter has a counter: both read the same layout.
            val counter = OmronAdvertisement.parse(advertisement?.data)?.readingCounter ?: return@mapNotNull null
            monitor.device.id to counter
        }
        log.log("heard ${heard.size} advertisement(s), ${moved.size} monitor(s) to sync")
        if (moved.isEmpty()) {
            val waitedOn = registry.devices.filter { it.id in awaited }.map { it.address }
            if (heard.any { said -> waitedOn.none { it.equals(said.address, ignoreCase = true) } }) listen()
            return
        }
        moved.forEach { (deviceId, counter) ->
            awaited[deviceId] = counter
            announce(deviceId)
        }
        listen()
    }

    /** Whether a reading [deviceId] takes starts its sync. */
    fun isAutomatic(deviceId: String): Boolean = store.isAutomatic(deviceId)

    /** The monitor's own switch: off, it is read only when its screen's button is tapped. */
    fun setAutomatic(deviceId: String, automatic: Boolean) {
        store.putAutomatic(deviceId, automatic)
        listen()
    }

    /**
     * A sync read the monitor's memory, asked for by anyone. With a reading newer than before
     * ([newestMoved]) the count accounted for is that reading's; with none, the count the sync
     * was started for, if it was started from here.
     */
    @Synchronized
    fun onRead(deviceId: String, newestMoved: Boolean) {
        val startedFor = awaited.remove(deviceId)
        val counted = if (newestMoved) store.lastNumber(deviceId) else startedFor
        counted?.let { store.putCounter(deviceId, it) }
        listen()
    }

    /** A sync of the monitor ended, however: it is no longer waited on. One that read it has listened again already. */
    @Synchronized
    fun onSyncEnded(deviceId: String) {
        awaited.remove(deviceId)
    }

    /** A monitor that can be listened for, with what passes when its count has left the one accounted for. */
    private class Monitor(val device: BleSensorDevice, counter: Int) {
        val filters = OmronAdvertisement.newReadingFilters(device.address, counter)
    }

    private fun monitors(): List<Monitor> = registry.devices.mapNotNull { device ->
        if (device.integration != OmronFamily.INTEGRATION || !device.enabled) return@mapNotNull null
        if (!store.isAutomatic(device.id) || !store.holdsKey(device.id) || store.isRefused(device.id)) return@mapNotNull null
        store.counter(device.id)?.let { Monitor(device, it) }
    }

    private companion object {
        /** [OmronAdvertisement.newReadingFilters] gives this many for a monitor. */
        const val FILTERS_EACH = 4
    }
}

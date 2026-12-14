package tech.mmarca.openwatch.devices.omron

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.wearlink.SecretSeal

/**
 * What the family keeps for a monitor, in the device's own state, so it goes with the device
 * when the device is removed: the session key its pairing left (sealed), its model, the number
 * of the last reading taken, its advertisement's counter as last accounted for, whether its readings start a sync, and its memory
 * as last read, each reading with what became of it. The keys are stored: do not rename them.
 */
@Singleton
class OmronStore @Inject constructor(
    private val state: DeviceStateRepository,
    private val seal: SecretSeal,
) {

    /** The key a pairing left, or null when none is kept or the one kept can no longer be opened. */
    fun key(deviceId: String): ByteArray? {
        val stored = state.get(deviceId, KEY_SESSION_KEY) ?: return null
        val hex = seal.open(stored) ?: return null
        return runCatching { hex.hexToByteArray() }.getOrNull()?.takeIf { it.size == OmronSecureSession.KEY_SIZE }
    }

    /** Whether a key is kept for the monitor, opened or not: what costs nothing to ask at every process start. */
    fun holdsKey(deviceId: String): Boolean = state.get(deviceId, KEY_SESSION_KEY) != null

    /** Keeps [key], sealed where the platform gives a key to seal with. A new key is one the monitor has not refused. */
    fun putKey(deviceId: String, key: ByteArray) {
        val hex = key.toHexString()
        state.put(deviceId, KEY_SESSION_KEY, seal.seal(hex) ?: hex)
        putRefused(deviceId, false)
    }

    /**
     * Whether the monitor refused the key kept for it at its last session: it was paired with
     * another host since, and must be paired here once more. A session it takes says otherwise.
     */
    fun isRefused(deviceId: String): Boolean = state.get(deviceId, KEY_REFUSED) != null

    fun putRefused(deviceId: String, refused: Boolean) = state.put(deviceId, KEY_REFUSED, "1".takeIf { refused })

    /** Whether a reading the monitor takes starts its sync: so, unless switched off for it. */
    fun isAutomatic(deviceId: String): Boolean = state.get(deviceId, KEY_AUTOMATIC) != OFF

    fun putAutomatic(deviceId: String, automatic: Boolean) = state.put(deviceId, KEY_AUTOMATIC, OFF.takeIf { !automatic })

    /**
     * The count in the monitor's advertisement that is accounted for: the one it showed when it
     * was paired, the one a sync was started for, or the newest reading's number once a sync
     * found a newer one. Another count than this is a reading to fetch. For a monitor paired
     * before this was kept, the last number taken; null when neither is known.
     */
    fun counter(deviceId: String): Int? =
        (state.get(deviceId, KEY_COUNTER)?.toIntOrNull() ?: lastNumber(deviceId))?.and(COUNTER_MASK)

    fun putCounter(deviceId: String, counter: Int) = state.put(deviceId, KEY_COUNTER, (counter and COUNTER_MASK).toString())

    fun model(deviceId: String): OmronModel? = OmronModel.of(state.get(deviceId, KEY_MODEL))

    fun putModel(deviceId: String, model: OmronModel) = state.put(deviceId, KEY_MODEL, model.id)

    /**
     * The number of the newest reading the family has taken from the monitor, or seen there
     * when it was paired: a reading is new when its number is after this one. Null before any
     * was seen.
     */
    fun lastNumber(deviceId: String): Int? = state.get(deviceId, KEY_LAST_NUMBER)?.toIntOrNull()

    fun putLastNumber(deviceId: String, number: Int) = state.put(deviceId, KEY_LAST_NUMBER, number.toString())

    /** When the monitor was last paired; null for one paired before this was kept. */
    fun pairedAt(deviceId: String): Instant? = state.get(deviceId, KEY_PAIRED_AT)?.toLongOrNull()?.let(Instant::ofEpochMilli)

    fun putPairedAt(deviceId: String, at: Instant) = state.put(deviceId, KEY_PAIRED_AT, at.toEpochMilli().toString())

    /** Whether the monitor's memory was looked at since it was paired, so what was in it then is known. */
    fun isBaselined(deviceId: String): Boolean = state.get(deviceId, KEY_BASELINED) != null

    /**
     * Takes [records], the monitor's memory as it is, as seen: the newest of them is the last
     * number, and what comes after it is new.
     */
    fun baseline(deviceId: String, records: List<OmronRecord>) {
        newest(records)?.let { putLastNumber(deviceId, it.number) }
        state.put(deviceId, KEY_BASELINED, "1")
    }

    /** The reading no other of [records] was taken after; the numbers wrap, so not simply the highest. */
    fun newest(records: List<OmronRecord>): OmronRecord? =
        records.firstOrNull { candidate -> records.none { OmronRecord.isAfter(it.number, candidate.number) } }

    /** The monitor's memory as last read, the newest reading first. */
    fun readings(deviceId: String): List<OmronReading> =
        state.keys(deviceId).filter { it.startsWith(KEY_READING) }
            .mapNotNull { key -> state.get(deviceId, key)?.let(OmronReading::decode) }
            .sortedWith(NEWEST_FIRST)

    /** Keeps [readings] as the monitor's memory, in place of what was kept: what the monitor dropped is dropped here. */
    fun putReadings(deviceId: String, readings: List<OmronReading>) {
        val kept = readings.mapNotNull { reading -> reading.record?.let { KEY_READING + it.number to reading.encode() } }.toMap()
        state.keys(deviceId).filter { it.startsWith(KEY_READING) && it !in kept }.forEach { state.put(deviceId, it, null) }
        kept.forEach { (key, value) -> state.put(deviceId, key, value) }
    }

    private companion object {
        const val KEY_READING = "omron.reading."

        /** By time where both have one; a reading without is placed by its number. */
        val NEWEST_FIRST = Comparator<OmronReading> { a, b ->
            val first = a.record
            val second = b.record
            when {
                first == null || second == null -> 0
                OmronRecord.isAfter(first.number, second.number) -> -1
                OmronRecord.isAfter(second.number, first.number) -> 1
                else -> 0
            }
        }
        const val KEY_SESSION_KEY = "omron.key"
        const val KEY_MODEL = "omron.model"
        const val KEY_LAST_NUMBER = "omron.last_number"
        const val KEY_BASELINED = "omron.baselined"
        const val KEY_PAIRED_AT = "omron.paired_at"
        const val KEY_REFUSED = "omron.refused"
        const val KEY_COUNTER = "omron.counter"
        const val KEY_AUTOMATIC = "omron.automatic"
        const val OFF = "0"

        /** The advertisement carries the low byte of a number. */
        const val COUNTER_MASK = 0xFF
    }
}

package tech.mmarca.openwatch.devices.wearos.calibration

import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.healthcalculations.signal.CalibrationStatus
import tech.mmarca.healthcalculations.signal.CuffEstimateValidation
import tech.mmarca.healthcalculations.signal.CuffPulseWavePair
import tech.mmarca.healthcalculations.signal.CuffPulseWavePairing
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.healthcalculations.signal.PulseWaveConfidence
import tech.mmarca.healthcalculations.signal.PulseWaveFeatures
import tech.mmarca.healthcalculations.signal.PulseWaveSlot
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave
import tech.mmarca.openwatch.wearlink.WearLinkPulseWaves

/** A cuff reading and the pulse-wave window it was paired with, as kept for the offline comparison. */
data class BpCalibrationPair(val pair: CuffPulseWavePair, val features: WearLinkPulseWave) {
    /** The window's confidence in whole percent, as the watch gave it. */
    val confidencePercent: Int get() = features.quality100

    /** Whether the window's confidence is good enough ([PulseWaveFeatures.GOOD_CONFIDENCE]) for the pair to count; a low one is kept and shown, not counted. */
    val isGood: Boolean get() = features.isGoodConfidence

    /** Whether the cuff's systolic is in the range the method works in (above 60, below 160 mmHg); a pair outside it is kept and shown, never counted. */
    val inRange: Boolean get() = isCountedSystolic(pair.cuff.systolicMmHg)

    /** Whether the pair counts for the calibration: a window of good confidence and a cuff systolic in range. */
    val counts: Boolean get() = isGood && inRange
}

/** A cuff systolic at or below this is outside the range the method works in (the Korean Society of Hypertension's position paper): not counted. */
private const val MIN_COUNTED_SYSTOLIC_EXCLUSIVE = 60

/** A cuff systolic at or above this is outside that range: not counted. */
private const val MAX_COUNTED_SYSTOLIC_EXCLUSIVE = 160

/** Whether a cuff systolic is in the range the method works in: above 60 and below 160 mmHg. */
fun isCountedSystolic(systolicMmHg: Int): Boolean =
    systolicMmHg > MIN_COUNTED_SYSTOLIC_EXCLUSIVE && systolicMmHg < MAX_COUNTED_SYSTOLIC_EXCLUSIVE

private val WearLinkPulseWave.isGoodConfidence: Boolean
    get() = quality100 >= PulseWaveConfidence.percent(PulseWaveFeatures.GOOD_CONFIDENCE)

/**
 * The pairs of cuff readings with pulse-wave windows, for checking the windows' features against a cuff
 * offline. Each new cuff reading is paired with the window nearest to it in time ([CuffPulseWavePairing]) once
 * both are on the phone, and the pair is kept in the watch's own state (`device_state`) with the window's
 * features, so it outlives the watch's four weeks of windows. Nothing here estimates a blood pressure and
 * nothing leaves the phone; the CSV for a debug build is [BpPairsCsv].
 */
@Singleton
class BpCalibrationPairs(
    private val cuffs: Set<@JvmSuppressWildcards CuffReadingSource>,
    private val windows: PulseWaveWindowSource,
    private val state: DeviceStateRepository,
    private val clock: () -> Long,
) {
    @Inject
    constructor(cuffs: Set<@JvmSuppressWildcards CuffReadingSource>, windows: PulseWaveWindowSource, state: DeviceStateRepository) :
        this(cuffs, windows, state, System::currentTimeMillis)

    private val lock = Mutex()

    /** Pairs the cuff readings that have no pair yet with the watch's windows; returns every pair kept, oldest first. */
    suspend fun refresh(deviceId: String): List<BpCalibrationPair> = lock.withLock {
        val kept = read(deviceId)
        // A cuff reading whose kept pair is weak waits for a better window, which may come with a later sync.
        val paired = kept.filter { it.isGood }.map { it.pair.cuff.atMillis }.toSet()
        val fresh = cuffs.flatMap { it.readings() }.sortedBy { it.atMillis }.filter { it.atMillis !in paired }
        if (fresh.isNotEmpty()) {
            val earliest = fresh.minOf { it.atMillis } - CuffPulseWavePairing.AUTOMATIC_TOLERANCE_MILLIS - CuffPulseWavePairing.ON_DEMAND_WINDOW_MILLIS
            val available = windows.since(deviceId, earliest)
            val byStart = available.associateBy { it.epochMillis }
            val used = kept.filter { it.isGood }.map { it.features.epochMillis }.toSet()
            // A window of good confidence is offered first; a cuff reading it leaves unpaired takes a weak one, kept but not counted.
            val good = CuffPulseWavePairing.pair(
                fresh,
                available.filter { it.isGoodConfidence }.map { PulseWaveSlot(it.epochMillis, it.onDemand) },
                usedWindowIds = used,
            )
            val taken = used + good.map { it.window.id }
            val weak = CuffPulseWavePairing.pair(
                fresh.filter { c -> good.none { it.cuff.atMillis == c.atMillis } },
                available.filterNot { it.isGoodConfidence }.map { PulseWaveSlot(it.epochMillis, it.onDemand) },
                usedWindowIds = taken,
            )
            for (pair in good + weak) {
                val features = byStart[pair.window.startMillis] ?: continue
                // A hand-entered reading may have no pulse: the window's own rate stands in, so the pulse is no cuff-side signal.
                val cuff = if (pair.cuff.pulseBpm > CuffReadingSource.NO_PULSE) pair.cuff else pair.cuff.copy(pulseBpm = rateOf(features))
                state.put(deviceId, KEY_PREFIX + cuff.atMillis, encode(BpCalibrationPair(pair.copy(cuff = cuff), features)))
            }
        }
        read(deviceId)
    }

    /** Where the calibration stands now, from the pairs already kept (see [refresh]). */
    fun status(deviceId: String): CalibrationStatus =
        CuffPulseWavePairing.status(read(deviceId).filter { it.counts }.map { it.pair }, clock())

    /** Whether the pairs kept pass the offline validation of an estimate ([CuffEstimateValidation]); counts and a verdict only. */
    fun estimateStatus(deviceId: String, zone: ZoneId = ZoneId.systemDefault()): BpEstimateStatus {
        val kept = read(deviceId)
        return BpEstimateStatus.of(CuffEstimateValidation.validate(BpEstimateStatus.samples(kept.filter { it.inRange }, zone)), kept.count { !it.isGood && it.inRange })
    }

    /** The pairs kept for [deviceId], oldest first. */
    fun pairs(deviceId: String): List<BpCalibrationPair> = read(deviceId)

    /** Drops the pair kept for the cuff reading taken at [atMillis], as its reading was removed; a reading is paired afresh if it comes back. */
    suspend fun forget(deviceId: String, atMillis: Long) = lock.withLock { state.put(deviceId, KEY_PREFIX + atMillis, null) }

    private fun rateOf(window: WearLinkPulseWave): Int =
        if (window.intervalMillis > 0) (MILLIS_PER_MINUTE / window.intervalMillis).toInt() else CuffReadingSource.NO_PULSE

    private fun read(deviceId: String): List<BpCalibrationPair> =
        state.keys(deviceId).filter { it.startsWith(KEY_PREFIX) }
            .mapNotNull { key -> state.get(deviceId, key)?.let(::decode) }
            .sortedBy { it.pair.cuff.atMillis }

    internal companion object {
        const val KEY_PREFIX = "bp.pair."
        private const val VERSION = "1"
        private const val FIELDS = 7
        private const val MILLIS_PER_MINUTE = 60_000L

        /** `1|<cuff millis>|<sys>|<dia>|<pulse>|<window distance millis>|<window line>` — the window as the link's `PW` line. */
        fun encode(p: BpCalibrationPair): String {
            val c = p.pair.cuff
            return listOf(VERSION, c.atMillis, c.systolicMmHg, c.diastolicMmHg, c.pulseBpm, p.pair.distanceMillis, p.features.line()).joinToString("|")
        }

        fun decode(text: String): BpCalibrationPair? {
            val f = text.split('|')
            if (f.size != FIELDS || f[0] != VERSION) return null
            val cuff = CuffReading(
                f[1].toLongOrNull() ?: return null,
                f[2].toIntOrNull() ?: return null,
                f[3].toIntOrNull() ?: return null,
                f[4].toIntOrNull() ?: return null,
            )
            val distance = f[5].toLongOrNull() ?: return null
            val window = WearLinkPulseWaves.parse(f[6]) ?: return null
            return BpCalibrationPair(
                CuffPulseWavePair(cuff, PulseWaveSlot(window.epochMillis, window.onDemand), distance),
                window,
            )
        }

        private fun WearLinkPulseWave.line(): String = WearLinkPulseWaves.format(this)

        /** The hour of day of [millis] where the phone is: the only time a CSV keeps. */
        fun hourOf(millis: Long, zone: ZoneId): Int = Instant.ofEpochMilli(millis).atZone(zone).hour
    }
}

package tech.mmarca.openwatch.wear.sources

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wear.MeasurementSource
import tech.mmarca.openwatch.wear.SpotKind

/**
 * One source of an HRV window: the [id] the wearer chooses it by, its [name] in the debug
 * protocol, and an instance each for the night's windows and for a spot HRV, since a source
 * holds one window at a time. [spot] is null for a source a spot HRV does not read.
 * [isPermitted] is false while a grant of its own is missing.
 */
internal class HrvOption(
    val id: MeasurementSource,
    val name: String,
    val night: HrvWindowSource,
    val spot: HrvWindowSource?,
    val isPermitted: () -> Boolean = { true },
)

/**
 * Where the night's skin temperature comes from. [holdLastMillis] is how long a reading stands
 * for a source that reports only a change, 0 for one that reports every reading.
 * [isWatchSensor]: a sensor of the watch itself, not a vendor's platform.
 * [allDay]: cheap enough to run whenever the watch is worn, not only while sleep is held. Its
 * daytime minutes then stay on the watch ([WearMetrics.SKIN_TEMPERATURE_DAY]) for the "now" card;
 * only the nights sync. A vendor sets it once it has measured what its source costs all day.
 */
internal class SkinSource(
    val source: SpotSource<SkinReading>,
    val holdLastMillis: Long,
    val isWatchSensor: Boolean,
    val allDay: Boolean = false,
)

/** One source the recording settings offer: its [id], its [label], and the [permission] to ask for before it, if any. */
internal class SourceChoice(val id: MeasurementSource, @StringRes val label: Int, val permission: String? = null)

/**
 * The sources a wearer chooses between, where a vendor offers more than the sensor: the heart
 * rate's and the HRV's, each in the order the setting steps through them, a [note] on what
 * choosing one means, and whether the vendor's platform last [refused] this app, with the
 * [refusedNote] that says how the wearer lifts it. [refused] reads a file at its first value.
 */
internal class SourceChoices(
    val heartRate: List<SourceChoice>,
    val hrv: List<SourceChoice>,
    @StringRes val note: Int,
    val refused: Flow<Boolean>,
    @StringRes val refusedNote: Int,
)

/**
 * The spot measurements only a vendor's platform has (an ECG, a body composition), which it
 * lists itself: [listed] is its last answer, kept, and [refresh] asks again without waiting.
 */
internal interface PlatformSpots {
    /** The kinds the platform last listed; empty until it was asked once. The first read loads a file. */
    val listed: StateFlow<Set<SpotKind>>

    /** Asks the platform again; the answer reaches [listed]. */
    fun refresh()

    /** The grant its trackers read under. */
    val permission: String

    fun ecg(): SpotSource<EcgSample>

    /** Whether [profile] holds everything a body composition needs of the wearer. */
    fun takes(profile: BodyProfile): Boolean

    /** A body composition for [profile]'s wearer; null while [takes] is false. */
    fun bodyComposition(profile: BodyProfile): SpotSource<BodyCompositionReading>?
}

/** A research capture of a vendor's raw signal to a file, for debuggable builds: started and stopped by hand. */
internal interface DebugCapture {
    val isAvailable: Boolean
    val isRunning: Boolean

    fun start(): Boolean

    fun stop()
}

/**
 * What the watch's vendors offer beyond the standard sensors, as the graph takes it: every
 * part is a contract of this package, and one a watch lacks is null or empty, never a
 * stand-in. A vendor's package builds its own; `vendor/Vendors.kt` joins them.
 */
internal class VendorSources(
    /** The heart rate's sources beside the sensor, by what the wearer chooses each as. */
    val heartRate: Map<MeasurementSource, HeartRateSource> = emptyMap(),
    /** The HRV windows' sources; the one under [MeasurementSource.RAW_SENSOR] is the default. */
    val hrv: List<HrvOption> = emptyList(),
    val skin: SkinSource? = null,
    /** The raw PPG of the pulse-wave log's windows, an instance of its own; null where the watch has none. */
    val pulseWave: RawPpgWindowSource? = null,
    /** The SpO2 source of the night's measurements, and a spot one's own instance of it. */
    val nightSpo2: SpotSource<Spo2Reading>? = null,
    val spotSpo2: SpotSource<Spo2Reading>? = null,
    /** The sweat loss estimate of a run or a walk; non-null only where the watch's service could give one. */
    val sweatLoss: SweatLossSource? = null,
    val platformSpots: PlatformSpots? = null,
    val bedtime: BedtimeSignal? = null,
    /** The wrist's movement from the vendor's own collector, for the sleep minutes; null where there is none. */
    val motion: MotionSource? = null,
    val choices: SourceChoices? = null,
    /** Lines for the status screen, as string resources. Reads settings: not on the main thread. */
    val statusNotes: () -> List<Int> = { emptyList() },
    val debugCapture: DebugCapture? = null,
    /** What of the vendor's the watch has, for the device report: a name and a count or a flag, never a reading. */
    val facts: () -> List<Pair<String, Any?>> = { emptyList() },
) {
    /** These sources, and [other]'s where these have none: for each part the first vendor to offer it wins. */
    fun or(other: VendorSources) = VendorSources(
        heartRate = other.heartRate + heartRate,
        hrv = hrv + other.hrv.filter { theirs -> hrv.none { it.id == theirs.id } },
        skin = skin ?: other.skin,
        pulseWave = pulseWave ?: other.pulseWave,
        nightSpo2 = nightSpo2 ?: other.nightSpo2,
        spotSpo2 = spotSpo2 ?: other.spotSpo2,
        sweatLoss = sweatLoss ?: other.sweatLoss,
        platformSpots = platformSpots ?: other.platformSpots,
        bedtime = bedtime ?: other.bedtime,
        motion = motion ?: other.motion,
        choices = choices ?: other.choices,
        statusNotes = { statusNotes() + other.statusNotes() },
        debugCapture = debugCapture ?: other.debugCapture,
        facts = { facts() + other.facts() },
    )
}

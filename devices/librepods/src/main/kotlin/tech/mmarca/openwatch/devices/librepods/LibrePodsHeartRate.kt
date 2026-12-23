package tech.mmarca.openwatch.devices.librepods

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.devices.core.DeviceLog
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * The heart rate LibrePods writes to Health Connect, read back as the earbuds' live readings while
 * someone collects them (the device screen, an app over OpenLink recording an activity): one read
 * every [POLL] of what came since the last, each sample a reading at the time it was measured.
 * LibrePods asks the earbuds for a reading a second and writes each, so a read brings about ten,
 * and nothing is lost between reads.
 *
 * Nothing is kept or written: the records are LibrePods', and Health Connect holds them already.
 * One read a [POLL] spends this app's Health Connect quota only while someone collects; in the
 * background it needs the background-read grant, and without it, or without the heart rate read,
 * there is no read and no reading.
 */
@Singleton
class LibrePodsHeartRate(
    private val reads: HealthConnectReads,
    private val scope: CoroutineScope,
    private val now: () -> Instant,
) {
    @Inject
    constructor(
        reads: HealthConnectReads,
        @ApplicationScope scope: CoroutineScope,
    ) : this(reads, scope, Instant::now)

    private val log = DeviceLog("LibrePods")
    private val streams = mutableMapOf<String, Flow<LiveReading>>()

    /** [device]'s readings: one read loop however many collect, running while anyone does and a few seconds after. */
    fun readings(device: BleSensorDevice): Flow<LiveReading> = synchronized(streams) {
        streams.getOrPut(device.id) {
            flow { poll() }.shareIn(scope, SharingStarted.WhileSubscribed(STOP_GRACE_MILLIS), replay = 0)
        }
    }

    /** Lets go of a removed device's stream; its reads end with its last collector. */
    fun forget(deviceId: String) {
        synchronized(streams) { streams.remove(deviceId) }
    }

    /**
     * The grants the reads need that the app lacks: the heart rate read, and the background read
     * where Health Connect offers it, for an app that records with the earbuds while OpenWatch is
     * closed.
     */
    suspend fun missingGrants(): Set<String> {
        val granted = reads.grantedPermissions()
        return buildSet {
            if (HeartRatePermission !in granted) add(HeartRatePermission)
            if (reads.isBackgroundReadAvailable() && BackgroundPermission !in granted) add(BackgroundPermission)
        }
    }

    private suspend fun FlowCollector<LiveReading>.poll() {
        // The newest sample sent; at first, how far back a reading still counts as live.
        var newest = now().minus(LOOK_BACK)
        var silent = false
        while (true) {
            val until = now()
            val wait = try {
                if (canRead()) {
                    silent = false
                    val samples = reads.readHeartRateSamples(LibrePods.PACKAGE, maxOf(newest, until.minus(LOOK_BACK)), until, PAGE)
                    samples.filter { it.beatsPerMinute in BPM_RANGE }.forEach { sample ->
                        emit(LiveReading(LiveReadingKind.HEART_RATE, sample.time.toEpochMilli(), sample.beatsPerMinute.toDouble()))
                    }
                    samples.lastOrNull()?.let { newest = it.time }
                } else if (!silent) {
                    silent = true
                    log.log("no heart rate read: a grant is missing")
                }
                POLL
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A refusal (the quota, a revoked grant) is waited out longer; the next read picks up where this one stopped.
                log.log("heart rate read failed: ${error::class.simpleName}")
                AFTER_FAILURE
            }
            delay(wait.toMillis())
        }
    }

    /** The heart rate read is granted, and other apps' records are visible now (the foreground, or the background grant). */
    private suspend fun canRead(): Boolean = HeartRatePermission in reads.grantedPermissions() && reads.readsOtherAppsDataNow()

    internal companion object {
        /** One read this often: a reading on screen at most this late, and about six reads a minute. */
        val POLL: Duration = Duration.ofSeconds(10)

        /** After a failed read. */
        val AFTER_FAILURE: Duration = Duration.ofSeconds(60)

        /** A sample older than this when it is read is not live: the first read and one after a gap look no further back. */
        val LOOK_BACK: Duration = Duration.ofSeconds(30)

        /** Records a read takes at most: LibrePods writes one a second, so a [LOOK_BACK] of them fits. */
        const val PAGE = 64

        const val STOP_GRACE_MILLIS = 5_000L
        val BPM_RANGE = 1L..300L

        val HeartRatePermission = HealthPermission.getReadPermission(HeartRateRecord::class)
        const val BackgroundPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    }
}

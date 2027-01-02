package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import tech.mmarca.healthcalculations.insights.CardioLoadConfidence
import tech.mmarca.healthcalculations.insights.CardioLoadTimeWindow
import tech.mmarca.healthcalculations.insights.calculateCardioLoad
import tech.mmarca.healthcalculations.insights.observedMaxHeartRateLookbackDays
import tech.mmarca.healthcalculations.model.DailySteps
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.insightHeartRate
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.healthcalculations.stats.lowerMedianOrNull
import tech.mmarca.openwatch.wearlink.DaySummary
import tech.mmarca.openwatch.devices.core.SharedSleepNight
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * Hands the watch the phone's figures for the last [DAYS] days after each
 * sync (`PUT_DAY`, [WearOsDaySummaries]): the night, the resting heart rate,
 * the active energy and the distance, which the watch shows on its own
 * tiles, and the morning's skin temperature variation from the phone's own
 * night medians. From any app in Health Connect, so the figures are the day's, not
 * only OpenWatch's own: a sync in the background without the right to read
 * other apps' data ([HealthConnectReads.readsOtherAppsDataNow]) sends none,
 * rather than figures that leave out every other app. A figure whose read
 * grant is missing stays off the watch. An extra, like [WearOsZoneSync]: a
 * failed read or an old watch app skips it, and it never fails the sync.
 */
internal class WearOsDaySync(
    private val healthConnect: HealthConnectReads,
    private val nodePort: WearOsNodePort,
    private val clock: () -> Instant,
    private val zone: () -> ZoneId,
    /** The night medians the phone's skin import keeps for a watch, which the morning's skin variation is taken from. */
    private val skinNights: (deviceId: String) -> List<WearOsSkinTemperatureImport.NightMedian> = { emptyList() },
    /** The nights a connected app resolved, by date; they replace the night picked from Health Connect. */
    private val sharedNights: () -> Map<Long, SharedSleepNight> = { emptyMap() },
    /** The energy this app wrote in the span, which the day totals hold. */
    private val heldEnergy: suspend (from: Instant, to: Instant) -> HeldEnergy,
    /** The declared body: age, sex, maximum and resting rate for the cardio load, as the watch was sent them. */
    private val profile: suspend () -> BodyProfile = { BodyProfile() },
) {

    suspend fun sync(device: BleSensorDevice, retry: WearOsLinkRetry) {
        val summaries = try {
            if (!healthConnect.readsOtherAppsDataNow()) {
                WearOsLog.log("days: not sent, other apps' data is not readable in the background")
                return
            }
            val zone = zone()
            val days = WearOsDaySummaries.lastDays(clock(), zone, DAYS)
            // A night that ended on the first day began the evening before.
            val from = days.first().minusDays(1).atStartOfDay(zone).toInstant()
            val to = days.last().plusDays(1).atStartOfDay(zone).toInstant()
            val granted = healthConnect.grantedPermissions()
            val sleep = if (SLEEP_READ in granted) read<SleepSessionRecord>(from, to) else emptyList()
            val resting = if (RESTING_READ in granted) read<RestingHeartRateRecord>(from, to) else emptyList()
            val totals = healthConnect.readDayTotals(days.first(), days.last())
            // Only beside a total: without the energy read grant there is none for a workout to be part of.
            val held = if (totals.values.any { it.activeKcal != null }) heldEnergy(from, to) else HeldEnergy(emptyList(), null)
            val loads = cardioLoads(days.last(), zone, granted)
            // The training status rests on four weeks: the days before the screens' week go as their load alone.
            val older = loads.byDay.filterKeys { it < days.first() }.toSortedMap()
                .map { (day, load) -> DaySummary(day.toEpochDay(), cardioLoad = load) }
            older + WearOsDaySummaries.summaries(days, zone, sleep, resting, totals, skinNights(device.id), sharedNights(), held).map {
                it.copy(cardioLoad = loads.byDay[LocalDate.ofEpochDay(it.epochDay)], restingBaselineBpm = loads.restingBaseline?.toInt())
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("days: not read: ${error.javaClass.simpleName}")
            return
        }
        val sent = try {
            retry.run { nodePort.pushDays(device.address, device.bluetoothName, summaries) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("days: not sent: ${error.javaClass.simpleName}")
            return
        }
        WearOsLog.log("days: ${if (sent) summaries.size else 0} sent")
    }

    /** The cardio load per day, and the resting baseline it was scored with. */
    private data class Loads(val byDay: Map<LocalDate, Int> = emptyMap(), val restingBaseline: Long? = null)

    /**
     * Each day's cardio load over four weeks, from everything Health Connect holds, prepared as
     * OpenVitals' cardio load screen prepares it: five-minute heart rate, the day's resting rate or
     * the median of the last 30 days, the highest rate of the year before. So both show one figure.
     * An extra of an extra: a failed read sends the days without it.
     */
    private suspend fun cardioLoads(today: LocalDate, zone: ZoneId, granted: Set<String>): Loads {
        if (HEART_RATE_READ !in granted) return Loads()
        return try {
            val days = (LOAD_DAYS - 1 downTo 0).map { today.minusDays(it.toLong()) }
            val from = days.first().atStartOfDay(zone).toInstant()
            val to = today.plusDays(1).atStartOfDay(zone).toInstant()
            val samples = read<HeartRateRecord>(from, to).flatMap { record -> record.samples }
                .map { HeartRateSample(it.time, it.beatsPerMinute, source = "") }
                .groupBy { it.time.atZone(zone).toLocalDate() }
            val resting = if (RESTING_READ in granted) {
                read<RestingHeartRateRecord>(today.minusDays(RESTING_DAYS - 1L).atStartOfDay(zone).toInstant(), to)
                    .groupBy { it.time.atZone(zone).toLocalDate() }
                    .mapValues { (_, records) -> records.map { it.beatsPerMinute }.average().roundToLong() }
            } else {
                emptyMap()
            }
            val baseline = resting.values.lowerMedianOrNull()
            val observedMax = healthConnect.readMaxHeartRate(to.minus(Duration.ofDays(observedMaxHeartRateLookbackDays)), to)
            val workouts = if (EXERCISE_READ in granted) read<ExerciseSessionRecord>(from.minus(1, ChronoUnit.DAYS), to) else emptyList()
            val totals = healthConnect.readDayTotals(days.first(), today)
            val body = profile()
            val byDay = days.mapNotNull { day ->
                val start = day.atStartOfDay(zone).toInstant()
                val end = day.plusDays(1).atStartOfDay(zone).toInstant()
                val estimate = calculateCardioLoad(
                    steps = totals[day]?.let {
                        DailySteps(day, steps = 0, distanceMeters = it.distanceMetres ?: 0.0, activeCaloriesKcal = it.activeKcal)
                    },
                    samples = insightHeartRate(samples[day].orEmpty(), start),
                    restingHeartRate = resting[day],
                    baselineRestingHeartRate = baseline,
                    observedMaxHeartRate = observedMax,
                    activityWindows = workouts.map { CardioLoadTimeWindow(maxOf(it.startTime, start), minOf(it.endTime, end)) }
                        .filter { it.start < it.end },
                    ageYears = body.ageYears(day),
                    explicitMaxHeartRate = body.maxHeartRateBpm?.toLong(),
                    sex = body.sex,
                )
                (day to estimate.score).takeIf { estimate.confidence != CardioLoadConfidence.NO_DATA }
            }.toMap()
            Loads(byDay, baseline)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("days: cardio load not read: ${error.javaClass.simpleName}")
            Loads()
        }
    }

    private suspend inline fun <reified T : Record> read(from: Instant, to: Instant): List<T> {
        val records = ArrayList<T>()
        healthConnect.forEachSyncRecordPage(T::class, from, to) { page -> page.filterIsInstanceTo(records) }
        return records
    }

    private companion object {
        /** The week the watch's screens show. */
        const val DAYS = 7
        const val LOAD_DAYS = 28
        /** What OpenVitals takes the resting baseline over. */
        const val RESTING_DAYS = 30
        val SLEEP_READ = HealthPermission.getReadPermission(SleepSessionRecord::class)
        val RESTING_READ = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        val HEART_RATE_READ = HealthPermission.getReadPermission(HeartRateRecord::class)
        val EXERCISE_READ = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    }
}

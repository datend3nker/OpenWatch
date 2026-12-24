package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Vo2MaxRecord
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.insights.RouteElevation
import tech.mmarca.openwatch.activityimport.RouteElevationCorrector
import tech.mmarca.openwatch.activityimport.RouteElevationOutcome
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.ActivityRepository
import tech.mmarca.openwatch.data.repository.insertNewer
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.ActivityWriteRequest
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * A band's workouts into Health Connect: those that started after the newest one written (or in
 * the last [HuaweiDaySync.FIRST_SYNC]), each with its totals and samples, as exercise sessions
 * with their series, down the same activity write the app's other watches use, and each one's
 * VO2 max. The cursor moves only past what was written: a workout held back for a missing grant
 * is fetched again once it is given. With none listed, or none new, it moves to a day back.
 *
 * A band lists a workout by its end, so the newest one written, asked for from after its start, is
 * listed at every sync: one written with all the band had of it ([HuaweiStore.writtenWorkouts]) is
 * not read again. One missing something (a route that did not come, a grant for its VO2 max) is,
 * for a day after its end.
 */
@Singleton
class HuaweiWorkoutSync(
    private val store: HuaweiStore,
    private val activities: ActivityRepository,
    private val records: HealthRecordStore,
    private val healthConnect: HealthConnectReads,
    private val elevation: RouteElevationCorrector,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
) {
    @Inject
    constructor(
        store: HuaweiStore,
        activities: ActivityRepository,
        records: HealthRecordStore,
        healthConnect: HealthConnectReads,
        elevation: RouteElevationCorrector,
    ) : this(store, activities, records, healthConnect, elevation, Instant::now, ZoneId::systemDefault)

    private val log = HuaweiLog

    /** A workout read from the band; [whole] when the band answered for all it says it has of it. */
    private class Fetched(val totals: HuaweiWorkoutTotals, val request: ActivityWriteRequest, val whole: Boolean)

    fun applies(capabilities: HuaweiCapabilities): Boolean = capabilities.supports(HuaweiWorkouts.SERVICE, HuaweiWorkouts.COUNT)

    suspend fun sync(device: BleSensorDevice, link: HuaweiLink, capabilities: HuaweiCapabilities): HuaweiDayOutcome {
        val end = now()
        val start = store.workoutCursor(device.id)?.plus(1) ?: end.minus(HuaweiDaySync.FIRST_SYNC).epochSecond
        val workouts = HuaweiWorkouts(link)
        val listed = workouts.list(start, end.epochSecond)
        // With nothing left to write the next sync asks from a day back (a workout still running is
        // listed once it ends), not the whole first window again, which a band with none refuses range by range.
        val dayBack = end.minus(OVERLAP).epochSecond
        if (listed.isEmpty()) {
            moveCursor(device.id, dayBack - 1)
            log.log("workouts: none in the range asked")
            return HuaweiDayOutcome(emptyMap(), emptySet())
        }
        val newSteps = capabilities.supports(HuaweiWorkouts.SERVICE, HuaweiWorkouts.CAPABILITY) && workouts.countsStepsNewWay()
        // A workout the band showed for another app is that app's to record: passed by, the cursor moving past it.
        var passedBy: Long? = null
        val written = store.writtenWorkouts(device.id)
        var held = 0
        var linked = 0
        val fetched = listed.mapNotNull { index ->
            val totals = workouts.totals(index.number) ?: return@mapNotNull null
            if (store.isLinkedWorkout(device.id, totals.startEpochSecond)) {
                linked++
                passedBy = maxOf(passedBy ?: 0, totals.startEpochSecond)
                log.log("workouts: one shown for another app, left to it")
                return@mapNotNull null
            }
            if (totals.startEpochSecond in written) {
                held++
                return@mapNotNull null
            }
            val samples = details(link, "samples") { (0 until index.sampleBlocks).flatMap { block -> workouts.samples(index.number, block, newSteps) } }
            val points = route(link, index, capabilities, device.id)
            val route = HuaweiWorkoutImport.routePoints(totals, points.orEmpty(), samples.orEmpty())
            // Where OpenVitals' elevation tiles cover the whole route, its altitudes and ascent are the tiles', as for a Garmin watch.
            val corrected = elevation.correctedPoints(route) { outcome -> if (outcome != RouteElevationOutcome.NOT_TRIED) log.log("route altitudes: $outcome") }
            val laps = details(link, "swim laps") { (0 until index.swimSegments).flatMap { segment -> workouts.swimLaps(index.number, segment) } }
            HuaweiWorkoutImport.request(
                totals,
                samples.orEmpty(),
                device.idSalt,
                route = corrected ?: route,
                routeAscentMeters = corrected?.let(RouteElevation::routeElevationGain),
                swimLaps = laps.orEmpty(),
            )?.let { Fetched(totals, it, whole = samples != null && points != null && laps != null) }
        }
        if (held > 0) log.log("workouts: $held written before, not read again")
        if (fetched.isEmpty()) {
            passedBy?.let { moveCursor(device.id, it) }
            if (held + linked == listed.size) moveCursor(device.id, dayBack - 1)
            return HuaweiDayOutcome(emptyMap(), emptySet())
        }
        val missing = fetched.flatMapTo(sortedSetOf()) { activities.activityWritePermissions(it.request) } - healthConnect.grantedPermissions()
        if (missing.isNotEmpty()) {
            log.log("workouts: ${fetched.size} held back, ${missing.size} grant(s) missing")
            return HuaweiDayOutcome(emptyMap(), setOf(SkippedSeries(HealthSeries.WORKOUTS, SkipReason.PERMISSION, missing)))
        }
        activities.writeActivityEntries(fetched.map { it.request })
        val bandDevice = HuaweiDayImport.device(device.bluetoothName, store.bandInfo(device.id)?.name)
        val skipped = mutableSetOf<SkippedSeries>()
        val vo2 = fetched.associateWith { HuaweiWorkoutImport.vo2(it.totals, zone(), device.idSalt, bandDevice) }
        val vo2Granted = VO2_WRITE in healthConnect.grantedPermissions()
        if (vo2.values.any { it != null }) {
            if (vo2Granted) records.insertNewer(vo2.values.filterNotNull()) else skipped += SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, setOf(VO2_WRITE))
        }
        val done = fetched.filter { (it.whole && (vo2Granted || vo2[it] == null)) || it.totals.endEpochSecond < dayBack }
        store.putWrittenWorkouts(device.id, done.map { it.totals.startEpochSecond })
        moveCursor(device.id, maxOf(fetched.maxOf { it.totals.startEpochSecond }, passedBy ?: 0))
        log.log("workouts: ${fetched.size} written")
        return HuaweiDayOutcome(mapOf(SyncTally.WORKOUTS to fetched.size), skipped)
    }

    /** Moves the cursor on to [epochSecond], never back: a long workout may have begun before the newest one written. */
    private fun moveCursor(deviceId: String, epochSecond: Long) {
        if (epochSecond > (store.workoutCursor(deviceId) ?: Long.MIN_VALUE)) store.putWorkoutCursor(deviceId, epochSecond)
    }

    /**
     * The route the band kept for the workout at [index], from its file on the newer file
     * service, or from the files an older band names on its older one; none where the band kept
     * none, null where it says it kept one and its file did not come or was empty. A session the band
     * revoked, or a link that dropped, is not swallowed: the sync goes on in a new one.
     */
    private suspend fun route(link: HuaweiLink, index: HuaweiWorkoutIndex, capabilities: HuaweiCapabilities, deviceId: String): List<HuaweiRoutePoint>? {
        if (!index.hasRoute) return emptyList()
        val older = HuaweiOlderFileDownload.keepsRoutes(capabilities)
        if (!capabilities.routesOnFileService && !older) return emptyList()
        return try {
            val points = if (older) {
                // An older band (a MagicWatch 2) names the files of the workout's route on its older service.
                val older = HuaweiOlderFileDownload(link)
                older.routeFileNames(index.number).flatMap { name -> HuaweiRouteFile.parse(older.download(name)) }.sortedBy { it.epochSecond }
            } else {
                HuaweiRouteFile.parse(HuaweiFileDownload(link).download(routeFileName(index.number), HuaweiFileType.GPS, 0, 0))
            }
            val china = chinaDatum(link, capabilities, deviceId)
            log.log("route: ${points.size} point(s)${if (china) ", from China's datum" else ""}")
            (if (china) points.map(HuaweiChinaCoordinates::toWgs84) else points).ifEmpty { null }
        } catch (error: HuaweiProtocolException) {
            if (link.isRevoked || error is HuaweiLinkLostException) throw error
            log.log("route not read: ${error::class.simpleName}")
            null
        }
    }

    /**
     * A workout's details ([what]: its samples, a swim's laps): null where the band does not
     * answer for them or refuses, as an older band does (a Band 6, an Honor Band 5), so
     * the workout is still written with its totals and the sync goes on to the next. A session the
     * band revoked, or a link that dropped, is not swallowed: the sync goes on in a new one.
     */
    private suspend fun <T> details(link: HuaweiLink, what: String, read: suspend () -> List<T>): List<T>? = try {
        read()
    } catch (error: HuaweiProtocolException) {
        if (link.isRevoked || error is HuaweiLinkLostException) throw error
        log.log("workout $what not read: ${error::class.simpleName}")
        null
    }

    /**
     * Whether the band records its routes in China's datum, as a band working for a Chinese account
     * does (it takes the phone's position so too): asked once of its GPS
     * parameters and kept; a band without them, or that does not answer, is taken as not.
     */
    private suspend fun chinaDatum(link: HuaweiLink, capabilities: HuaweiCapabilities, deviceId: String): Boolean {
        store.chinaDatum(deviceId)?.let { return it }
        if (!capabilities.supports(HuaweiGps.SERVICE, HuaweiGps.PARAMS)) return false
        val china = try {
            HuaweiGps.support(link.request(HuaweiGps.SERVICE, HuaweiGps.PARAMS, HuaweiGps.askParams()).tlv()).mars
        } catch (error: HuaweiTimeoutException) {
            return false
        }
        store.putChinaDatum(deviceId, china)
        return china
    }

    private companion object {
        fun routeFileName(number: Int) = "${number}_gps.bin"

        val OVERLAP: java.time.Duration = java.time.Duration.ofDays(1)
        val VO2_WRITE = HealthPermission.getWritePermission(Vo2MaxRecord::class)
    }
}

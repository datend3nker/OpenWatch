package tech.mmarca.openwatch.devices.garmin.wellness

import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.StepsRecord
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.devices.garmin.FitCounterWatermark

/**
 * The day's total ascent of a monitoring file (`monitoring`, field 35, millimetres) as floors.
 * The shapes are those of real Fenix, Vivoactive, Vivosmart and Vivomove files: the total is
 * restated where a file begins and ends, and restarts at the watch's midnight.
 */
class FitFloorsImportTest {

    private val zone: ZoneId = ZoneId.of("Europe/Madrid")

    private fun local(day: Int, hour: Int = 0, minute: Int = 0): Instant =
        LocalDateTime.of(2024, 1, day, hour, minute).atZone(zone).toInstant()

    private fun monitoringBytes(
        ascent: List<Pair<Instant, Long>>,
        steps: List<Pair<Instant, Int>> = emptyList(),
    ): ByteArray {
        val data = FitW().fileId(32)
        data.def(1, 55, listOf(tsField, listOf(35, 4, 0x86)))
        for ((at, millimetres) in ascent) data.u8(1).u32(fitTimestamp(at)).u32(millimetres)
        data.def(2, 55, listOf(tsField, listOf(3, 4, 0x86)))
        for ((at, count) in steps) data.u8(2).u32(fitTimestamp(at)).u32(count.toLong())
        return fitWrap(data.toBytes())
    }

    /** One sync of the files [ascent] lists, differenced against [previous]. */
    private fun sync(
        vararg ascent: List<Pair<Instant, Long>>,
        steps: List<Pair<Instant, Int>> = emptyList(),
        previous: Map<String, FitCounterWatermark> = emptyMap(),
    ): FitCounterImport {
        val counters = ascent
            .map { fitMonitoringCounters(parseGarminWellness(monitoringBytes(it, steps)).monitoring!!) }
            .reduce(FitMonitoringCounters::merge)
        return fitMonitoringCounterRecords(counters, previous = previous, zone = zone)
    }

    private fun floors(import: FitCounterImport): List<FloorsClimbedRecord> =
        import.records.filterIsInstance<FloorsClimbedRecord>().sortedBy { it.startTime }

    private fun floorsOn(import: FitCounterImport, day: Int): Double =
        floors(import).filter { it.startTime.atZone(zone).dayOfMonth == day }.sumOf { it.floors }

    @Test
    fun `a climb is written as floors of three metres, when it happened`() {
        val import = sync(
            listOf(local(18, 9) to 0L, local(18, 10) to 6_000L, local(18, 11) to 6_000L, local(18, 12) to 10_500L),
        )

        assertEquals(listOf(2.0, 1.5), floors(import).map { it.floors })
        assertEquals(local(18, 9), floors(import)[0].startTime)
        assertEquals(local(18, 10), floors(import)[0].endTime)
        assertEquals("garmin_fit_floors_${local(18, 11).toEpochMilli()}", floors(import)[1].metadata.clientRecordId)
    }

    @Test
    fun `an ascent the watch did not fill in is no reading`() {
        assertNull(parseGarminWellness(monitoringBytes(listOf(local(18, 9) to 0xFFFFFFFFL))).monitoring)
    }

    @Test
    fun `midnight says the old total and zero at one instant, in either order`() {
        val evening = listOf(local(18, 8) to 0L, local(18, 20) to 12_000L, local(19) to 12_000L)
        val morning = listOf(local(19) to 0L, local(19, 8) to 3_000L)

        for (import in listOf(sync(evening, morning), sync(morning, evening))) {
            assertEquals(4.0, floorsOn(import, 18), 1e-9)
            assertEquals(1.0, floorsOn(import, 19), 1e-9)
        }
        // Without the day before, its total is still not the new day's.
        assertEquals(1.0, floorsOn(sync(listOf(local(19) to 12_000L, local(19) to 0L, local(19, 8) to 3_000L)), 19), 1e-9)
    }

    @Test
    fun `a first reading after a restart counts whole, though the zero was never seen`() {
        val yesterday = sync(listOf(local(18, 8) to 0L, local(18, 23) to 12_000L))
        val today = sync(listOf(local(19, 9) to 4_500L), previous = yesterday.watermarks)

        assertEquals(1.5, floorsOn(today, 19), 1e-9)
    }

    @Test
    fun `the next sync adds only what was climbed since, and rewrites the open record whole`() {
        val file = listOf(local(18, 9) to 0L, local(18, 9, 5) to 3_000L)
        val first = sync(file)
        val second = sync(file + listOf(local(18, 9, 10) to 6_000L, local(18, 12) to 9_000L), previous = first.watermarks)

        val latest = (floors(first) + floors(second)).associate { it.metadata.clientRecordId to it.floors }
        assertEquals(3.0, latest.values.sum(), 1e-9)
        // A file read again restates the open record as it stands.
        assertEquals(
            floors(first).map { it.metadata.clientRecordId to it.floors },
            floors(sync(file, previous = first.watermarks)).map { it.metadata.clientRecordId to it.floors },
        )
    }

    @Test
    fun `a watermark from before floors counts only the climb after it`() {
        // The total it does not know may be yesterday's, restated just past midnight.
        val today = mapOf("2024-01-19" to FitCounterWatermark(local(19, 9), steps = 500, stepsByType = mapOf(-1 to 500)))
        assertEquals(1.0, floorsOn(sync(listOf(local(19, 10) to 30_000L, local(19, 11) to 33_000L), previous = today), 19), 1e-9)

        val yesterday = mapOf("2024-01-18" to FitCounterWatermark(local(18, 23), steps = 500, stepsByType = mapOf(-1 to 500)))
        val import = sync(listOf(local(19) to 30_000L, local(19, 7) to 0L, local(19, 8) to 3_000L), previous = yesterday)
        assertEquals(1.0, floorsOn(import, 19), 1e-9)
    }

    @Test
    fun `the steps beside the floors stay as they were`() {
        val steps = listOf(local(18, 9) to 100, local(18, 9, 20) to 700, local(18, 11) to 900)
        val import = sync(listOf(local(18, 9, 10) to 3_000L), steps = steps)

        assertEquals(900L, import.records.filterIsInstance<StepsRecord>().sumOf { it.count })
        assertEquals(1.0, floorsOn(import, 18), 1e-9)
    }
}

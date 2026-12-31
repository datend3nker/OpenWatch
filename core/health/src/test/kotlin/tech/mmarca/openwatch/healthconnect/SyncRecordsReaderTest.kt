package tech.mmarca.openwatch.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRecordsReaderTest {

    private val start = Instant.parse("2026-12-26T18:00:00Z")
    private val end = Instant.parse("2026-12-27T09:00:00Z")

    private fun steps(count: Long) =
        StepsRecord(start, ZoneOffset.UTC, start.plusSeconds(300), ZoneOffset.UTC, count, Metadata.manualEntry())

    private fun request(origins: Set<DataOrigin>, pageToken: String?) =
        ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.between(start, end), origins, pageSize = 1000, pageToken = pageToken)

    /** Without the origin on each page Health Connect refuses a type the app may only write. */
    @Test
    fun `every page asks for the given origins only`() = runTest {
        val own = setOf(DataOrigin("tech.mmarca.openwatch"))
        val client = mockk<HealthConnectClient> {
            coEvery { readRecords(request(own, pageToken = null)) } returns ReadRecordsResponse(listOf(steps(10)), "more")
            coEvery { readRecords(request(own, pageToken = "more")) } returns ReadRecordsResponse(listOf(steps(20)), null)
        }
        val read = mutableListOf<Long>()

        SyncRecordsReader({ client }).forEachRecordPage(StepsRecord::class, start, end, own) { page -> page.mapTo(read) { (it as StepsRecord).count } }

        assertEquals(listOf(10L, 20L), read)
    }

    @Test
    fun `without an origin every app's records are asked for`() = runTest {
        val client = mockk<HealthConnectClient> {
            coEvery { readRecords(request(emptySet(), pageToken = null)) } returns ReadRecordsResponse(listOf(steps(10)), null)
        }
        var pages = 0

        SyncRecordsReader({ client }).forEachRecordPage(StepsRecord::class, start, end) { pages++ }

        assertEquals(1, pages)
    }
}

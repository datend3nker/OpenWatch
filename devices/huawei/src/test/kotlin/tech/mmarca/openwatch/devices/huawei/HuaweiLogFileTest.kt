package tech.mmarca.openwatch.devices.huawei

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HuaweiLogFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `lines written are read back in order by a later process, with their times`() {
        val file = File(folder.root, "log.txt")
        val first = HuaweiLogFile(file, capacity = 10)
        assertTrue(first.read().isEmpty())
        first.append(Instant.ofEpochMilli(1_000), "sync start: requested")
        first.append(Instant.ofEpochMilli(2_000), "sync failed: band out of reach")

        val read = HuaweiLogFile(file, capacity = 10).read()

        assertEquals(
            listOf(Instant.ofEpochMilli(1_000) to "sync start: requested", Instant.ofEpochMilli(2_000) to "sync failed: band out of reach"),
            read,
        )
    }

    @Test
    fun `the file is cut back to the newest lines, when read and once it holds twice as many`() {
        val file = File(folder.root, "log.txt")
        val log = HuaweiLogFile(file, capacity = 3)
        log.read()
        repeat(5) { log.append(Instant.ofEpochMilli(it.toLong()), "line $it") }
        assertEquals(5, file.readLines().size)

        log.append(Instant.ofEpochMilli(5), "line 5")

        assertEquals(listOf("3 line 3", "4 line 4", "5 line 5"), file.readLines())
        file.appendText("not a line of the log\n6 line 6\n7 line 7\n")
        assertEquals(listOf("line 5", "line 6", "line 7"), HuaweiLogFile(file, capacity = 3).read().map { it.second })
        assertEquals(3, file.readLines().size)
    }

    @Test
    fun `the log takes back what an earlier process left, before its own lines, and writes on`() {
        val file = File(folder.root, "kept.txt")
        file.writeText("1000 sync failed: band out of reach\n")
        val mark = HuaweiLog.mark()

        HuaweiLog.keepIn(file)
        HuaweiLog.log("link held")
        // Twice: the read hands this process's lines over after the first wait was queued.
        HuaweiLog.awaitWritten()
        HuaweiLog.awaitWritten()

        val lines = HuaweiLog.lines(zone = ZoneOffset.UTC)
        val earlier = lines.indexOf("01-01 00:00:01.000 sync failed: band out of reach")
        assertTrue(earlier >= 0)
        assertTrue(lines.indexOfFirst { it.endsWith(" app started") } > earlier)
        // A mark of this process leaves the earlier one's lines out.
        assertEquals(listOf("app started", "link held"), HuaweiLog.lines(since = mark).map { it.substringAfter(' ').substringAfter(' ') }.takeLast(2))
        val written = file.readLines().map { it.substringAfter(' ') }
        assertEquals("sync failed: band out of reach", written.first())
        assertTrue(written.containsAll(listOf("app started", "link held")))
    }
}

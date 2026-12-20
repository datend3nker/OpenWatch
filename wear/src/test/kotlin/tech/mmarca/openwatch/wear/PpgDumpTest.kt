package tech.mmarca.openwatch.wear

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PpgDumpTest {
    @get:Rule val folder = TemporaryFolder()

    private fun dumps(dir: File) = dir.listFiles()!!.map { it.name }.sorted()

    @Test
    fun `a window is written with its outcome, motion and samples`() {
        val dir = File(folder.root, "debug")
        PpgDump.write(dir, 1_700_000_000_000L, doubleArrayOf(1.0, 41.0), doubleArrayOf(100_000.0, 100_250.0), 0.0123, "stored")
        val lines = File(dir, "ppg-1700000000000.csv").readLines()
        assertEquals(listOf("# outcome=stored", "# motion=0.012300", PpgDump.HEADER, "1.000,100000.0", "41.000,100250.0"), lines)
    }

    @Test
    fun `only the last twenty dumps stay, ordered by their epoch`() {
        val dir = folder.newFolder("debug")
        File(dir, "protocol-20260101.jsonl").writeText("{}")
        // 999 sorts after 1000 as text; the epoch's length is what orders it.
        PpgDump.write(dir, 999L, DoubleArray(0), DoubleArray(0), null, "old")
        for (i in 0 until PpgDump.KEEP) PpgDump.write(dir, 1_000L + i, DoubleArray(0), DoubleArray(0), null, "x")
        val names = dumps(dir)
        assertEquals(PpgDump.KEEP + 1, names.size)
        assertFalse(names.contains("ppg-999.csv"))
        assertTrue(names.contains("protocol-20260101.jsonl"))
        assertTrue(names.contains("ppg-${1_000L + PpgDump.KEEP - 1}.csv"))
    }

    @Test
    fun `removeAll clears the dumps and leaves the protocol`() {
        val dir = folder.newFolder("debug")
        File(dir, "protocol-20260101.jsonl").writeText("{}")
        PpgDump.write(dir, 1_000L, DoubleArray(0), DoubleArray(0), null, "x")
        PpgDump.removeAll(dir)
        assertEquals(listOf("protocol-20260101.jsonl"), dumps(dir))
    }
}

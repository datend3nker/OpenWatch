package tech.mmarca.openwatch.devices.huawei

import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A satellite data package as other free tools write it, and the messages it is served with. */
class HuaweiEphemerisTest {

    private val rtcm = ByteArray(700) { it.toByte() }

    @Test
    fun `a package reads its time, its kinds and their files, and one missing a named file reads as none`() {
        val pack = HuaweiEphemerisPackage.read(EphemerisPackages.zip(1_766_400_000_000, mapOf("HW_AGNSS_RTCM_33" to rtcm)))!!
        assertEquals(1_766_400_000_000, pack.madeAtMillis)
        val entry = pack.entry(EphemerisPackages.AGNSS_TAG)!!
        assertEquals(3, entry.version)
        assertEquals(listOf("HW_AGNSS_RTCM_33"), entry.files)
        assertArrayEquals(rtcm, pack.file(entry, "HW_AGNSS_RTCM_33"))
        assertNull(pack.entry("higeo/v1/gnssinfo?type=0x0024/HW_AGNSS"))

        val ionosphere = HuaweiEphemerisPackage.read(EphemerisPackages.zip(1, mapOf("ION" to rtcm), tag = "x?type=HW_PRECSION_ION&v=1"))!!
        assertEquals(listOf("ION"), ionosphere.entry("x?type=HW_PRECSION_ION&v=2")!!.files)

        val broken = EphemerisPackages.zip(1, mapOf("A" to rtcm)).let { String(it, Charsets.ISO_8859_1).replace("5f0c1d2e/A", "5f0c1d2e/B").toByteArray(Charsets.ISO_8859_1) }
        assertNull(HuaweiEphemerisPackage.read(broken))
        assertNull(HuaweiEphemerisPackage.read(ByteArray(10)))
    }

    @Test
    fun `a part goes in numbered units of the watch's size, as much as one request covers`() {
        val terms = HuaweiEphemeris.Terms(unitSize = 300, maxPart = 650, kind = 1)
        val units = HuaweiEphemeris.units(rtcm, offset = 0, terms = terms)
        assertEquals(listOf(301, 301, 51), units.map { it.size })
        assertEquals(listOf(0, 1, 2), units.map { it[0].toInt() })
        assertArrayEquals(rtcm.copyOfRange(300, 600), units[1].copyOfRange(1, 301))
        // The rest of the file, from where the watch asks next.
        assertEquals(listOf(50), HuaweiEphemeris.units(rtcm, offset = 650, terms = terms).map { it.size - 1 })
    }

    @Test
    fun `the watch's question and terms read, the file's checksum and stored name are the vendor app's`() {
        assertEquals(1, HuaweiEphemeris.operation(huaweiTlv { child(0x81) { byte(0x02, 1); int(0x03, 1_766_400_000) } }))
        assertEquals(EphemerisPackages.AGNSS_TAG to 3, HuaweiEphemeris.wanted(huaweiTlv { child(0x81) { byte(0x04, 30); byte(0x05, 3); string(0x06, EphemerisPackages.AGNSS_TAG) } }))
        val terms = HuaweiEphemeris.terms(huaweiTlv { string(0x01, "1.0"); byte(0x02, 0); short(0x03, 300); int(0x04, 1_024); short(0x05, 30); byte(0x06, 1) })!!
        assertEquals(listOf(300, 1_024, 1), listOf(terms.unitSize, terms.maxPart, terms.kind))
        assertNull(HuaweiEphemeris.terms(huaweiTlv { int(0x7F, 100_001) }))

        val info = HuaweiEphemeris.fileInfo(rtcm)
        assertEquals(700, info.int(0x02))
        assertEquals(HuaweiFrames.crc16(rtcm), info.int(0x03))
        val hash = MessageDigest.getInstance("SHA-256").digest("6479248AA3F7".toByteArray()).joinToString("") { "%02X".format(it) }
        assertEquals(hash + "HW_AGNSS_RTCM_33", HuaweiEphemeris.storedName("64:79:24:8a:a3:f7", "HW_AGNSS_RTCM_33"))
    }
}

package tech.mmarca.openwatch.devices.omron

import java.time.LocalDateTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The layouts the monitor's bytes are read by: its advertisement, a stored reading, the clock record, a memory frame. */
class OmronLayoutsTest {

    @Test
    fun `the advertisement says whether the monitor is pairing and whether its clock is set`() {
        // As the X2+ Connect sent them: idle and never set up, then with -P- on its display.
        val idle = OmronAdvertisement.parse("08040800f10002000003".hexToByteArray())
        val pairing = OmronAdvertisement.parse("080c0800f10002000003".hexToByteArray())

        assertEquals(OmronAdvertisement(registeredUsers = 0, clockInvalid = true, pairingMode = false, readingCounter = 2), idle)
        assertEquals(OmronAdvertisement(registeredUsers = 0, clockInvalid = true, pairingMode = true, readingCounter = 2), pairing)
        assertEquals(1, OmronAdvertisement.parse("09010000".hexToByteArray())?.registeredUsers)
        // With a user registered the layout is another, and no byte of it is taken for the counter.
        assertNull(OmronAdvertisement.parse("08010a00f10004000003000000".hexToByteArray())?.readingCounter)
    }

    @Test
    fun `a reading taken after the last one passes the filters, and nothing else does`() {
        val address = "D3:C7:69:F4:1B:21"
        val filters = OmronAdvertisement.newReadingFilters(address, counter = 2)
        fun heard(advertisement: String, from: String = address) = filters.any { it.matches(from, advertisement.hexToByteArray()) }

        // As the X2+ Connect sent them: with reading 2 its newest, then with reading 4.
        assertFalse(heard("08000a00f10002000003"))
        assertTrue(heard("08000a00f10004000003"))
        assertTrue(heard("08000a00f10003000003"))
        // Another monitor's reading is not this one's.
        assertFalse(heard("08000a00f10004000003", from = "D3:C7:69:F4:1B:22"))
        // With a user registered the layout is another: the byte there is not known to count.
        assertFalse(heard("08010a00f10004000003000000"))
        // Sixteen readings on with none heard: the bits listened to are back where they were.
        assertFalse(heard("08000a00f10012000003"))
    }

    @Test
    fun `the filters follow the counter across the byte's end, whatever the address's case`() {
        val filters = OmronAdvertisement.newReadingFilters("D3:C7:69:F4:1B:21", counter = 0xFF)
        fun heard(advertisement: String) = filters.any { it.matches("d3:c7:69:f4:1b:21", advertisement.hexToByteArray()) }

        assertFalse(heard("08000a00f100ff010003"))
        assertTrue(heard("08000a00f10000020003"))
    }

    @Test
    fun `another layout, a short one or none is not read`() {
        assertNull(OmronAdvertisement.parse("0304".hexToByteArray()))
        assertNull(OmronAdvertisement.parse("08".hexToByteArray()))
        assertNull(OmronAdvertisement.parse(null))
    }

    @Test
    fun `the models are found by the name a monitor advertises`() {
        assertEquals(OmronModel.HEM_7188T1, OmronModel.named("X2+ Connect_D3C769F41B21"))
        assertEquals(OmronModel.HEM_7188T1, OmronModel.named("M2+ Connect_0011"))
        assertNull(OmronModel.named("BLEsmart_0000"))
        assertNull(OmronModel.named(null))
        assertEquals(OmronModel.HEM_7188T1, OmronModel.of("HEM-7188T1"))
    }

    @Test
    fun `a reading taken while the monitor's clock was not set has no time`() {
        // As an X2+ Connect stamped them: 2024-01-01 00:00, and 63 for the second.
        val unset = slot(number = 1, year = 2024, month = 1, day = 1, hour = 0, minute = 0).also { it[6] = (it[6].toInt() or 0x3F).toByte() }

        val record = OmronRecord.parse(unset)

        assertNull(record?.time)
        assertEquals(1, record?.number)
        assertEquals(120, record?.systolicMmHg)
    }

    @Test
    fun `a stored reading gives its pressures, pulse, time, number and flags`() {
        val record = OmronRecord.parse(slot(systolic = 128, diastolic = 82, pulse = 64, number = 0x0102, irregular = true, loose = true))

        assertEquals(
            OmronRecord(
                systolicMmHg = 128,
                diastolicMmHg = 82,
                pulseBpm = 64,
                time = LocalDateTime.of(2026, 12, 13, 21, 45, 7),
                number = 0x0102,
                irregularPulse = true,
                bodyMovement = false,
                cuffLoose = true,
            ),
            record,
        )
        assertTrue(OmronRecord.parse(slot(movement = true))!!.bodyMovement)
    }

    @Test
    fun `a reading from a clock that was never set has no time and is still a reading`() {
        val record = OmronRecord.parse(slot(month = 0, day = 0))

        assertNull(record!!.time)
        assertEquals(120, record.systolicMmHg)
    }

    @Test
    fun `an empty slot, a cleared one and a short one are no reading`() {
        assertNull(OmronRecord.parse(ByteArray(16) { 0xFF.toByte() }))
        assertNull(OmronRecord.parse(ByteArray(16).also { it[0] = 95 }))
        assertNull(OmronRecord.parse(ByteArray(8)))
    }

    @Test
    fun `a reading's number is after another the nearer way round`() {
        assertTrue(OmronRecord.isAfter(number = 11, baseline = 10))
        assertFalse(OmronRecord.isAfter(number = 10, baseline = 10))
        assertFalse(OmronRecord.isAfter(number = 9, baseline = 10))
        assertTrue(OmronRecord.isAfter(number = 2, baseline = 0xFFFE))
        assertFalse(OmronRecord.isAfter(number = 0xFFFE, baseline = 2))
    }

    @Test
    fun `the clock record is read, and stamped with its flag and checksum`() {
        val read = ByteArray(16) { (0x10 + it).toByte() }.also { it[4] = 0x20 }
        val now = LocalDateTime.of(2026, 12, 13, 21, 45, 7)

        val stamped = OmronClock.stamped(read, now)!!

        assertEquals(now, OmronClock.time(stamped))
        assertEquals(0x21, stamped[4].toInt())
        assertEquals(stamped.take(14).sumOf { it.toInt() and 0xFF } and 0xFF, stamped[14].toInt() and 0xFF)
        // The bytes a host does not own stay as the monitor had them.
        assertArrayEquals(read.copyOfRange(0, 4), stamped.copyOfRange(0, 4))
        assertArrayEquals(read.copyOfRange(5, 8), stamped.copyOfRange(5, 8))
        assertEquals(read[15], stamped[15])
    }

    @Test
    fun `a clock record with no date reads as none, and a short one is not stamped`() {
        assertNull(OmronClock.time(ByteArray(16)))
        assertNull(OmronClock.stamped(ByteArray(8), LocalDateTime.of(2026, 1, 1, 0, 0)))
        assertNull(OmronClock.stamped(ByteArray(16), LocalDateTime.of(1999, 1, 1, 0, 0)))
    }

    @Test
    fun `the commands are the vendor's bytes`() {
        assertEquals("0800000000100018", OmronMemoryPackets.open().toHexString())
        assertEquals("080f000000000007", OmronMemoryPackets.close().toHexString())
        assertEquals("080fffffff0000f8", OmronMemoryPackets.close(failed = true).toHexString())
        assertEquals("08010001c43800f4", OmronMemoryPackets.read(0x01C4, 0x38).toHexString())
        assertEquals("0a01c00080020102004a", OmronMemoryPackets.write(0x0080, byteArrayOf(1, 2)).toHexString())
    }

    @Test
    fun `an answer is read by its type, and one that does not check out is not`() {
        val block = OmronMemoryPackets.parse("0a81000010020a0b0098".hexToByteArray()) as OmronReply.Block
        assertEquals(0x0010, block.address)
        assertArrayEquals(byteArrayOf(0x0a, 0x0b), block.data)

        assertEquals(OmronReply.ReadRefused(0x0010, 4), OmronMemoryPackets.parse("088100001002049f".hexToByteArray()))
        assertEquals(OmronReply.Ended(0), OmronMemoryPackets.parse("088f000000000087".hexToByteArray()))
        assertEquals(OmronReply.Ended(2), OmronMemoryPackets.parse("088f000000000285".hexToByteArray()))
        assertEquals(
            OmronReply.Control(OmronMemoryPackets.TYPE_WRITTEN, 0x0080, 0),
            OmronMemoryPackets.parse("0981c00080000000c8".hexToByteArray()),
        )

        // A wrong checksum, a length that is not the frame's, a cut block.
        assertNull(OmronMemoryPackets.parse("088f000000000086".hexToByteArray()))
        assertNull(OmronMemoryPackets.parse("098f000000000087".hexToByteArray()))
        assertNull(OmronMemoryPackets.parse("088100001004009d".hexToByteArray()))
    }

    @Test
    fun `an answer's type and address come from its command`() {
        assertEquals(OmronMemoryPackets.TYPE_OPENED, OmronMemoryPackets.replyType(OmronMemoryPackets.open()))
        assertEquals(OmronMemoryPackets.TYPE_BLOCK, OmronMemoryPackets.replyType(OmronMemoryPackets.read(0x10, 8)))
        assertEquals(OmronMemoryPackets.TYPE_WRITTEN, OmronMemoryPackets.replyType(OmronMemoryPackets.write(0x10, ByteArray(1))))
        assertEquals(OmronMemoryPackets.TYPE_ENDED, OmronMemoryPackets.replyType(OmronMemoryPackets.close()))
        assertEquals(0x01C4, OmronMemoryPackets.address(OmronMemoryPackets.read(0x01C4, 8)))
    }
}

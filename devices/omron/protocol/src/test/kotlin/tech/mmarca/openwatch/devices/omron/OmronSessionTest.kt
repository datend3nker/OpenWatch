package tech.mmarca.openwatch.devices.omron

import java.time.LocalDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** A session against the simulated monitor: the pairing, a resume, the memory, and what goes wrong. */
class OmronSessionTest {

    private val model = OmronModel.HEM_7188T1
    private val monitor = FakeMonitor()
    private val now = LocalDateTime.of(2026, 12, 13, 21, 45, 7)

    @Test
    fun `a pairing that registers and closes clean leaves both sides the same key`() = runTest {
        val key = pairAndRegister()

        assertEquals(OmronSecureSession.KEY_SIZE, key.size)
        assertArrayEquals(key, monitor.keptKey)
        assertEquals(now, OmronClock.time(monitor.memory.copyOfRange(model.settingsAddress + model.clockOffset, 0x4C)))
    }

    @Test
    fun `registering mirrors the index as it was read and writes nothing else`() = runTest {
        for (i in 0 until 0x2C) monitor.memory[model.settingsAddress + i] = (0x40 + i).toByte()

        pairAndRegister()

        assertArrayEquals(
            monitor.memory.copyOfRange(model.settingsAddress, model.settingsAddress + model.indexSize),
            monitor.memory.copyOfRange(model.mirrorAddress, model.mirrorAddress + model.indexSize),
        )
        val writes = monitor.commands.filter { it[1] == 0x01.toByte() && it[2] == 0xC0.toByte() }
        assertEquals(listOf(model.mirrorAddress, model.mirrorAddress + model.clockOffset), writes.map(OmronMemoryPackets::address))
    }

    @Test
    fun `a pairing whose close is not accepted leaves the monitor no key`() = runTest {
        monitor.closeCode = 2
        val session = OmronSession(monitor, model)
        session.pair()
        session.openMemory()
        session.register(now)

        assertFalse(session.closeMemory())
        assertNull(monitor.keptKey)
    }

    @Test
    fun `a monitor that is not in pairing mode refuses the pairing`() = runTest {
        monitor.pairingMode = false

        val refused = runCatching { OmronSession(monitor, model).pair() }.exceptionOrNull()

        assertEquals(0x26, (refused as OmronRefusedException).code)
    }

    @Test
    fun `a later session resumes with the key and reads the stored readings`() = runTest {
        val key = pairAndRegister()
        monitor.store(0, slot(systolic = 131, number = 7))
        monitor.store(29, slot(systolic = 118, number = 8))

        val session = OmronSession(monitor, model)
        session.resume(key)
        session.openMemory()
        val slots = session.slots()
        assertTrue(session.closeMemory())

        assertEquals(30, slots.size)
        assertEquals(131, OmronRecord.parse(slots[0])?.systolicMmHg)
        assertEquals(8, OmronRecord.parse(slots[29])?.number)
        // The memory starts as zeros here; a real monitor's empty slots are 0xFF.
        assertNull(OmronRecord.parse(slots[1]))
        // Nine reads of a block for 480 bytes, none longer than the model allows.
        val reads = monitor.commands.filter { it[1] == 0x01.toByte() && it[2] == 0x00.toByte() }.takeLast(9)
        assertTrue(reads.all { (it[5].toInt() and 0xFF) <= model.blockSize })
    }

    @Test
    fun `a session with another key is refused, by the monitor ending the link on its proof`() = runTest {
        pairAndRegister()

        val refused = runCatching { OmronSession(monitor, model).resume(ByteArray(16) { 9 }) }.exceptionOrNull()

        // No error frame, so no code: the X2+ Connect says nothing.
        assertNull((refused as OmronRefusedException).code)
    }

    @Test
    fun `the clock is read and set in a resumed session`() = runTest {
        val key = pairAndRegister()
        val later = now.plusDays(3)

        val session = OmronSession(monitor, model)
        session.resume(key)
        session.openMemory()
        val record = session.clock()
        assertEquals(now, OmronClock.time(record))
        session.setClock(record, later)
        assertEquals(later, OmronClock.time(session.clock()))
        session.closeMemory()
    }

    @Test
    fun `the monitor's authentication is asked again while it is pending`() = runTest {
        monitor.pendingAuthentications = 3

        assertNotNull(pairAndRegister())
    }

    @Test
    fun `a command the link dropped the answer of is sent again`() = runTest {
        val key = pairAndRegister()
        val session = OmronSession(monitor, model)
        session.resume(key)
        monitor.dropAnswers = 2

        session.openMemory()

        assertTrue(session.closeMemory())
    }

    @Test
    fun `a monitor that never answers ends the session`() = runTest {
        val key = pairAndRegister()
        val session = OmronSession(monitor, model)
        session.resume(key)
        monitor.dropAnswers = 10

        assertThrows(OmronProtocolException::class.java) { kotlinx.coroutines.test.runTest { session.openMemory() } }
    }

    @Test
    fun `a memory not yet full is read up to the first slot the monitor never wrote`() = runTest {
        val key = pairAndRegister()
        for (index in 0 until 9) monitor.store(index, slot(number = index + 1))
        val session = OmronSession(monitor, model)
        session.resume(key)
        session.openMemory()

        // Nine slots: two whole blocks of three and a half, a third the monitor refuses, then slot by slot.
        monitor.writtenSlots = 9
        assertEquals((1..9).toList(), session.slots().map { OmronRecord.parse(it)?.number })

        monitor.writtenSlots = 1
        assertEquals(listOf(1), session.slots().map { OmronRecord.parse(it)?.number })

        // A monitor never used gives no slots, and the session goes on.
        monitor.writtenSlots = 0
        assertTrue(session.slots().isEmpty())
        assertTrue(session.closeMemory())
    }

    @Test
    fun `a refused read of the settings fails, and a monitor that ends the session fails the readings`() = runTest {
        val key = pairAndRegister()
        val session = OmronSession(monitor, model)
        session.resume(key)
        session.openMemory()

        monitor.refuseReadAt = model.settingsAddress + model.clockOffset
        assertTrue(runCatching { session.clock() }.exceptionOrNull() is OmronReadRefusedException)

        monitor.endSessionOnReadAt = model.recordsAddress
        val failure = runCatching { session.slots() }.exceptionOrNull()
        assertTrue(failure is OmronProtocolException && failure !is OmronReadRefusedException)
    }

    @Test
    fun `nothing is read before the session is authenticated`() = runTest {
        val failure = runCatching { OmronSession(monitor, model).openMemory() }.exceptionOrNull()

        assertTrue(failure is OmronProtocolException)
    }

    private suspend fun pairAndRegister(): ByteArray {
        val session = OmronSession(monitor, model)
        val key = session.pair()
        session.openMemory()
        session.register(now)
        assertTrue(session.closeMemory())
        return key
    }
}

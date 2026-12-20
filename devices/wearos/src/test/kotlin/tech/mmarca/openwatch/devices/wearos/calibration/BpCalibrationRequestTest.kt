package tech.mmarca.openwatch.devices.wearos.calibration

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.healthcalculations.signal.CuffPulseWavePair
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.healthcalculations.signal.PulseWaveSlot
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** Synthetic times and values only. */
class BpCalibrationRequestTest {
    private val minute = 60_000L
    private val t0 = 1_700_000_000_000L
    private var now = t0
    private val state = FakeDeviceStateRepository()
    private val request = BpCalibrationRequest(state) { now }

    private fun pairAt(cuffAt: Long) = BpCalibrationPair(
        CuffPulseWavePair(CuffReading(cuffAt, 120, 80, 64), PulseWaveSlot(cuffAt - minute, true), minute),
        WearLinkPulseWave(cuffAt - minute, 24, 26, 87, 812, 1960, 3400, -640, -310, 42, true),
    )

    @Test
    fun `no request, none shown`() {
        assertEquals(BpCalibrationRequestState.NONE, request.state("w", emptyList()))
    }

    @Test
    fun `a request is open for thirty minutes`() {
        assertEquals(WearLinkBpCalibration.format(t0), request.begin("w"))
        now = t0 + 29 * minute
        assertEquals(BpCalibrationRequestState.REQUESTED, request.state("w", emptyList()))
        now = t0 + 31 * minute
        assertEquals(BpCalibrationRequestState.NONE, request.state("w", emptyList()))
    }

    @Test
    fun `a cuff reading after the request ends it, an older one does not`() {
        request.begin("w")
        now = t0 + 5 * minute
        assertEquals(BpCalibrationRequestState.REQUESTED, request.state("w", listOf(pairAt(t0 - 20 * minute))))
        assertEquals(BpCalibrationRequestState.NONE, request.state("w", listOf(pairAt(t0 + 4 * minute))))
    }

    @Test
    fun `a request the watch did not take is forgotten`() {
        request.begin("w")
        request.cancel("w")
        assertEquals(BpCalibrationRequestState.NONE, request.state("w", emptyList()))
    }
}

package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl

/**
 * The header's capability set, off the pure seam [WearLinkServerHost.capabilitiesFor]:
 * skin and SpO2 gate apart — a Pixel's raw skin sensor announces `sk` without
 * `o2` — and no source means no key. No watch needed.
 */
class WearLinkServerHostTest {

    private fun caps(live: Boolean = true, hrv: Boolean = true, skin: Boolean = true, spo2: Boolean = true, ecg: Boolean = true) =
        WearLinkServerHost.capabilitiesFor(
            liveHeartRate = live,
            hrvAvailable = hrv,
            skinAvailable = skin,
            spo2Available = spo2,
            ecgAvailable = ecg,
        )

    @Test
    fun `a watch with no ECG announces neither the recordings nor the traces`() {
        val without = caps(ecg = false)
        assertFalse(WearLinkProtocol.CAP_ECG in without)
        assertFalse(WearLinkProtocol.CAP_ECG_TRACE in without)
        assertTrue(WearLinkProtocol.CAP_ECG in caps(ecg = true))
        assertTrue(WearLinkProtocol.CAP_ECG_TRACE in caps(ecg = true))
    }

    @Test
    fun `every watch says it can tell what it is built of`() {
        assertTrue(WearLinkProtocol.CAP_HARDWARE in caps())
        assertTrue(WearLinkProtocol.CAP_HARDWARE in caps(live = false, hrv = false, skin = false, spo2 = false))
    }

    @Test
    fun `a Pixel's raw skin sensor announces skin without SpO2`() {
        val capabilities = caps(skin = true, spo2 = false)
        assertTrue(WearLinkProtocol.CAP_SKIN_TEMPERATURE in capabilities)
        assertFalse(WearLinkProtocol.CAP_SPO2 in capabilities)
    }

    @Test
    fun `a Samsung tracker alone announces SpO2 without skin`() {
        val capabilities = caps(skin = false, spo2 = true)
        assertTrue(WearLinkProtocol.CAP_SPO2 in capabilities)
        assertFalse(WearLinkProtocol.CAP_SKIN_TEMPERATURE in capabilities)
    }

    @Test
    fun `no skin source announces neither key`() {
        val capabilities = caps(skin = false, spo2 = false)
        assertFalse(WearLinkProtocol.CAP_SKIN_TEMPERATURE in capabilities)
        assertFalse(WearLinkProtocol.CAP_SPO2 in capabilities)
    }

    @Test
    fun `both sources announce both keys`() {
        val capabilities = caps(skin = true, spo2 = true)
        assertTrue(WearLinkProtocol.CAP_SKIN_TEMPERATURE in capabilities)
        assertTrue(WearLinkProtocol.CAP_SPO2 in capabilities)
    }

    @Test
    fun `no HRV source takes the respiratory rate with it`() {
        val capabilities = caps(hrv = false)
        assertFalse(WearLinkProtocol.CAP_HRV in capabilities)
        assertFalse(WearLinkProtocol.CAP_RESPIRATORY_RATE in capabilities)
        assertTrue(WearLinkProtocol.CAP_HRV in caps(hrv = true))
    }

    @Test
    fun `every watch takes the phone's notifications, whatever its sensors`() {
        assertTrue(WearLinkProtocol.CAP_NOTIFICATIONS in caps())
        assertTrue(WearLinkProtocol.CAP_NOTIFICATIONS in caps(live = false, hrv = false, skin = false, spo2 = false))
    }

    @Test
    fun `a workout's pause and route lines are never capabilities themselves`() {
        val capabilities = caps()
        assertFalse("wp" in capabilities)
        assertFalse("wr" in capabilities)
        assertTrue(WearLinkProtocol.CAP_WORKOUTS in capabilities)
    }

    @Test
    fun `every watch announces live and next with the other workout capabilities`() {
        val capabilities = caps()
        assertTrue(WearLinkWorkoutControl.CAPABILITY_LIVE in capabilities)
        assertTrue(WearLinkWorkoutControl.CAPABILITY_NEXT in capabilities)
        assertTrue(WearLinkWorkoutControl.CAPABILITY_STEPS in capabilities)
        assertEquals("lv", WearLinkWorkoutControl.CAPABILITY_LIVE)
        assertEquals("nx", WearLinkWorkoutControl.CAPABILITY_NEXT)
        assertTrue(WearLinkWorkoutControl.CAPABILITY_PROFILE in capabilities)
        assertEquals("sp", WearLinkWorkoutControl.CAPABILITY_PROFILE)
    }
}

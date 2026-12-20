package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkBpCalibrationTest {

    @Test
    fun `a request is the minute it was made and reads back`() {
        val value = WearLinkBpCalibration.format(1_800_000_090_000L)
        assertEquals("30000001", value)
        assertEquals(30_000_001L, WearLinkBpCalibration.parse(value))
    }

    @Test
    fun `none and nonsense are no request, only none is valid`() {
        assertNull(WearLinkBpCalibration.parse(WearLinkBpCalibration.NONE))
        assertNull(WearLinkBpCalibration.parse("x"))
        assertNull(WearLinkBpCalibration.parse("-5"))
        assertTrue(WearLinkBpCalibration.isValid(WearLinkBpCalibration.NONE))
        assertTrue(WearLinkBpCalibration.isValid("42"))
        assertFalse(WearLinkBpCalibration.isValid("x"))
        assertFalse(WearLinkBpCalibration.isValid("-5"))
    }

    @Test
    fun `a time before the first minute still makes a request`() {
        assertEquals(1L, WearLinkBpCalibration.parse(WearLinkBpCalibration.format(0L)))
    }

    @Test
    fun `the request travels as a setting and the older watch's refusal is the protocol's`() {
        val value = WearLinkBpCalibration.format(1_800_000_000_000L)
        assertEquals(
            WearLinkProtocol.Request.SetPreference(WearLinkBpCalibration.KEY, value),
            WearLinkProtocol.parseRequest("SET_PREF ${WearLinkBpCalibration.KEY} $value"),
        )
    }
}

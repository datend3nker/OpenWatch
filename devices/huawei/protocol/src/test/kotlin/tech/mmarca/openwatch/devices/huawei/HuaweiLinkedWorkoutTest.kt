package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A workout the phone runs, shown on the band: the messages as Huawei Health sent them on 2026-12-20. */
class HuaweiLinkedWorkoutTest {

    @Test
    fun `the start, the pause and the end are the vendor app's messages`() {
        // 17/01 as sent at 11:14:06: a run, started now.
        val start = HuaweiLinkedWorkout.control(HuaweiLinkedWorkout.START, sport = 1, nowEpochSecond = 0x6B27AA6E, startEpochSecond = 0x6B27AA6E)
        assertEquals(
            "813202010103010105010106046B27AA6E87120804000000000904000000000A04000000000B01010C046B27AA6E0D01000E0100",
            start.encode().huaweiHex(),
        )
        assertEquals("010101", HuaweiLinkedWorkout.link(on = true).encode().huaweiHex())
        assertEquals("010100", HuaweiLinkedWorkout.link(on = false).encode().huaweiHex())
        assertEquals("0100", HuaweiLinkedWorkout.prepare().encode().huaweiHex())
        assertEquals("8100", HuaweiLinkedWorkout.status().encode().huaweiHex())
    }

    @Test
    fun `the posture each second is the vendor app's message`() {
        assertEquals(
            "011C68772E6C696E6B6167652E77617463682E706F73747572652E617070" +
                "021F68772E6C696E6B6167652E77617463682E706F73747572652E646576696365" +
                "0304000493E1040492F1C307050492F1C307860B8709080411E1A926090100",
            HuaweiLinkedWorkout.posture(0x92F1C307L).encode().huaweiHex(),
        )
    }

    @Test
    fun `a second's figures go in the vendor app's fields, order and units`() {
        val figures = HuaweiLinkedFigures(
            phase = HuaweiLinkedPhase.STOPPED, elapsedSeconds = 248, distanceMetres = 136.0, speedMetresPerSecond = 1.0,
            averageSpeedMetresPerSecond = 0.5483, maxSpeedMetresPerSecond = 4.0, activeKcal = 11.0, totalKcal = 17.0,
            ascentMetres = 4.0, descentMetres = 4.0, heartRateBpm = 79, steps = 134, cadence = 39,
        )

        val body = HuaweiLinkedWorkout.figures(figures, sport = 1, atEpochSecond = 0x6B27AB6A)

        assertEquals("hw.sport.linkage.app", body.string(0x01))
        assertEquals("hw.sport.linkage.device", body.string(0x02))
        assertEquals(0xC354, body.int(0x03))
        val fields = body.child(0x86)!!.children(0x87).map { field ->
            Triple(field.bytes(0x08)!!.huaweiHex(), field.bytes(0x09)?.size ?: 0, field.bytes(0x09)?.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) })
        }
        // The ids and sizes of the app's message, the empty slots included.
        assertEquals(
            listOf(
                "02FB013E" to 4, "02FB031D" to 4, "02FB0366" to 1, "02FB033F" to 2, "02FB0322" to 1, "02FB0289" to 4, "02FB0391" to 1,
                "FFFFFFFF" to 0, "02FB0257" to 2, "02FB01AB" to 4, "FFFFFFFF" to 0, "02FB035A" to 2, "02FB037A" to 2, "02FB024F" to 2,
                "02FB03F3" to 2, "02FB0076" to 2, "02FB00CC" to 1, "02FB03C6" to 2, "02FB0263" to 2, "FFFFFFFF" to 0, "FFFFFFFF" to 0,
                "02FB002B" to 1, "02FB035D" to 4, "02FB02F1" to 2, "02FB0315" to 2, "02FB01AC" to 4, "02FB02CC" to 4, "02FB030D" to 2,
                "02FB0326" to 4,
            ),
            fields.map { it.first to it.second },
        )
        val values = fields.associate { it.first to it.third }
        // As the app sent them at the end of the walk: 136 m, 0.55 m/s on average (197), 14.4 km/h at most, 11 and 17 kcal.
        assertEquals(1360L, values["02FB031D"])
        assertEquals(197L, values["02FB037A"])
        assertEquals(1440L, values["02FB0263"])
        assertEquals(11_000L, values["02FB0289"])
        assertEquals(17_000L, values["02FB035D"])
        assertEquals(40L, values["02FB01AB"])
        assertEquals(3L, values["02FB0322"])
        assertEquals(129L, values["02FB002B"])
        assertEquals(1000L, values["02FB03F3"])
        assertEquals(79L, values["02FB0366"])
        assertEquals(248L, values["02FB01AC"])
        assertNull(values["FFFFFFFF"])
    }

    @Test
    fun `no heart rate goes as the band's none, and a standstill as no pace`() {
        val values = HuaweiLinkedWorkout.figures(HuaweiLinkedFigures(HuaweiLinkedPhase.RUNNING, 2, speedMetresPerSecond = 0.0), 2, 0)
            .child(0x86)!!.children(0x87).associate { it.bytes(0x08)!!.huaweiHex() to it.bytes(0x09) }

        assertEquals(0xFF, values.getValue("02FB0366")!!.single().toInt() and 0xFF)
        assertEquals(0, values.getValue("02FB03F3")!!.sumOf { it.toInt() })
        assertEquals(130, values.getValue("02FB002B")!!.single().toInt() and 0xFF)
    }

    @Test
    fun `the band's own figures are read back, and a run, a walk and a ride are the ones it shows`() {
        val band = huaweiTlv {
            string(0x01, "hw.sport.linkage.device")
            string(0x02, "hw.sport.linkage.app")
            int(0x03, 0xC354)
            child(0x86) {
                child(0x87) { int(0x08, 0x02FB0366); byte(0x09, 86) }
                child(0x87) { int(0x08, 0x02FB02CC); int(0x09, 120) }
                child(0x87) { int(0x08, 0x02FB02F1); short(0x09, 91) }
            }
        }

        val figures = HuaweiLinkedWorkout.bandFigures(band)!!

        assertEquals(86, HuaweiLinkedWorkout.bandHeartRate(figures))
        assertEquals(120L, HuaweiLinkedWorkout.bandSteps(figures))
        assertEquals(91, HuaweiLinkedWorkout.bandCadence(figures))
        assertNull(HuaweiLinkedWorkout.bandFigures(huaweiTlv { string(0x01, "hw.sport.linkage.app") }))
        assertEquals(1, HuaweiLinkedWorkout.sport(56))
        assertEquals(2, HuaweiLinkedWorkout.sport(79))
        assertEquals(3, HuaweiLinkedWorkout.sport(8))
        assertNull(HuaweiLinkedWorkout.sport(37))
        assertTrue(HuaweiLinkedWorkout.available(Band11.CAPABILITIES))
        assertFalse(HuaweiLinkedWorkout.available(HuaweiCapabilities.NONE))
    }
}

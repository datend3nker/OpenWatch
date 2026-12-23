package tech.mmarca.openwatch.devices.huawei

/**
 * What a HUAWEI Band 11 (model Candy-B19FB, software 6.0.0.125) answered on 2026-12-18 when
 * asked what it is and what it can do: the commands it flagged out of every id from 01 to 50 of
 * each service it has, its newer abilities, and its file bits. Nothing here is a wearer's.
 */
public object Band11 {
    public const val MODEL: String = "Candy-B19FB"
    public const val SOFTWARE: String = "6.0.0.125(SP7C00M02)"
    public const val NAME: String = "CDY-B19"

    /** The services the band has, each with the commands it takes. */
    public val COMMANDS: Map<Int, Set<Int>> = mapOf(
        0x01 to "01 02 03 04 05 06 07 08 0d 0e 0f 11 13 1d 21 28 29 2a 2b 2c 30 31 33 35 37 3a",
        0x02 to "01 02 03 04 06 08 0a 0b 0c",
        0x04 to "01",
        0x07 to "01 02 03 06 07 09 0a 0b 0c 0d 0e 0f 13 16 17 18 19 1a 1d 1e 1f 20 21 22 23 24 25 28 29",
        0x08 to "01 03 05",
        0x09 to "01 02 03 04 05 06 07 08 09 0c 0d 0e 0f 10 11 12 13 14",
        0x0A to "01 02 03 04 05 06 07 08 09 0a",
        0x0B to "01 02 03",
        0x0C to "01",
        0x0F to "01 02 03 04 05 06 07 08 09 0a 0b 0c",
        0x14 to "",
        0x16 to "01 02 03 04 05 06",
        0x17 to "01 02 03 04 05 06 07 08 09 0a 0b 0c 0e 11 12 14 15 16 17",
        0x18 to "01 02 03 04 05 06 07 08 09",
        0x19 to "01 02 03",
        0x1A to "01 02 03 04 05 06",
        0x1B to "02 03 04 06 07 08 09 0a 0b 0c 0d 0e 11 12 13 14 15 16 17 18 1a",
        0x20 to "09",
        0x21 to "01 02",
        0x25 to "02",
        0x27 to "01 02 03 04 05 06 08 09 0a 0b 0c 0d 0e",
        0x28 to "",
        0x2B to "",
        0x2E to "01 03",
        0x30 to "01 02 03",
        0x32 to "01 02 03 04 05",
        0x34 to "01",
        0x35 to "02 03 04",
    ).mapValues { (_, ids) -> ids.split(' ').filter { it.isNotEmpty() }.map { it.toInt(16) }.toSet() }

    /** The newer abilities, a bit each from the lowest bit of the first byte. */
    public val EXPAND: ByteArray =
        "FF7F014206C37442A0A6BC7222698A4B87AAA10D6EFDCC8A8F511901594DA48A0A42100001000001".huaweiHexBytes()

    /** Sleep, stress and a workout's route all come over the newer file service. */
    public const val FILE_BITS: Int = 0x0E

    /** The band's abilities as the phone would know them had it asked about every command. */
    public val CAPABILITIES: HuaweiCapabilities = HuaweiCapabilities(COMMANDS, EXPAND, FILE_BITS)
}

/** Makes this band answer for what it is and can do as a Band 11 does, with its battery at [battery] percent. */
public fun FakeHuaweiBand.answerAsBand11(battery: Int = 87) {
    commands[0x01 to 0x07] = {
        huaweiTlv {
            string(0x07, Band11.SOFTWARE)
            string(0x0A, Band11.MODEL)
            string(0x11, Band11.NAME)
        }
    }
    commands[0x01 to 0x05] = { asked -> huaweiTlv { bytes(0x01, asked.bytes(0x01)!!) } }
    commands[0x01 to 0x08] = { huaweiTlv { byte(0x01, battery) } }
    // Being told it is set up: each answered "done" (0x3E, the device status, never is).
    for (setup in listOf(0x01 to 0x30, 0x01 to 0x35, 0x01 to 0x3F, 0x1A to 0x05)) commands[setup] = { huaweiTlv { int(0x7F, 0x186A0) } }
    commands[0x01 to 0x3D] = { huaweiTlv { byte(0x01, 2) } }
    commands[0x01 to 0x02] = { asked ->
        val services = asked.bytes(0x01)!!
        huaweiTlv { bytes(0x02, ByteArray(services.size) { if ((services[it].toInt() and 0xFF) in Band11.COMMANDS) 1 else 0 }) }
    }
    commands[0x01 to 0x03] = { asked ->
        huaweiTlv {
            child(0x81) {
                var service = 0
                for (entry in asked.child(0x81)!!.entries) {
                    when (entry.tag) {
                        0x02 -> {
                            service = entry.value[0].toInt() and 0xFF
                            byte(0x02, service)
                        }
                        0x03 -> {
                            val has = Band11.COMMANDS[service] ?: emptySet()
                            bytes(0x04, ByteArray(entry.value.size) { if ((entry.value[it].toInt() and 0xFF) in has) 1 else 0 })
                        }
                    }
                }
            }
        }
    }
    commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, Band11.EXPAND) } }
    // What it shows of a notification: 100 characters of text, and a call's number apart.
    commands[0x02 to 0x02] = {
        huaweiTlv {
            child(0x81) {
                child(0x82) {
                    child(0x90) {
                        child(0x91) {
                            byte(0x12, 0x01)
                            byte(0x13, 0x02)
                            short(0x14, 100)
                        }
                        child(0x91) {
                            byte(0x12, 0x07)
                            byte(0x13, 0x02)
                            short(0x14, 30)
                        }
                    }
                }
            }
        }
    }
    commands[0x01 to 0x31] = {
        huaweiTlv {
            byte(0x01, 0x0F)
            byte(0x02, Band11.FILE_BITS)
            byte(0x03, 0x03)
        }
    }
}

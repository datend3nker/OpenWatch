package tech.mmarca.openwatch.devices.huawei

/**
 * Makes this band keep [alarms] as a band does: listed when asked, all replaced by a write
 * (an empty first slot clears them), and a smart alarm where [smart] is given.
 */
public fun FakeHuaweiBand.keepAlarms(alarms: MutableList<HuaweiAlarm>, smart: Array<HuaweiSmartAlarm?>? = null) {
    val done = huaweiTlv { int(0x7F, 0x186A0) }
    commands[0x08 to 0x03] = { HuaweiAlarms.eventBody(alarms) }
    commands[0x08 to 0x01] = { body ->
        alarms.clear()
        alarms += HuaweiAlarms.parseList(body).filter { it.hour != 0 || it.minute != 0 || it.enabled || it.days.isNotEmpty() || it.name.isNotEmpty() }
        done
    }
    if (smart != null) {
        commands[0x08 to 0x04] = { smart[0]?.let(HuaweiAlarms::smartBody) ?: huaweiTlv { child(0x81) {} } }
        commands[0x08 to 0x02] = { body ->
            smart[0] = HuaweiAlarms.parseSmart(body)
            done
        }
    }
}

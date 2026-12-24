package tech.mmarca.openwatch.devices.huawei

/**
 * Makes this band's weather screen answer: it opens ([opens]), says what it shows in the bits
 * of [support], [extended] and [sunMoon], and takes the weather and the forecast.
 */
public fun FakeHuaweiBand.answerWeather(support: Int = 0x7B, extended: Int = 0x07, sunMoon: Int = 0x01, opens: Boolean = true) {
    val done = huaweiTlv { int(0x7F, 0x186A0) }
    commands[0x0F to 0x09] = { huaweiTlv { int(0x7F, if (opens) 0x186A0 else 0x186A1) } }
    commands[0x0F to 0x05] = { done }
    commands[0x0F to 0x02] = { huaweiTlv { byte(0x01, support) } }
    commands[0x0F to 0x06] = { huaweiTlv { byte(0x01, extended) } }
    commands[0x0F to 0x0A] = { huaweiTlv { int(0x01, sunMoon) } }
    commands[0x0F to 0x01] = { done }
    commands[0x0F to 0x08] = { done }
}

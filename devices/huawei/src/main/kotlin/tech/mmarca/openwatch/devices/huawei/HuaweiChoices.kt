package tech.mmarca.openwatch.devices.huawei

import java.time.LocalTime

/**
 * The band's settings the wearer chooses on the phone. A band does not say what it is set to,
 * so these are sent when chosen and once after pairing, never at every connection: what the
 * wearer changes on the band itself stays until the phone's choice changes.
 */
data class HuaweiChoices(
    val autoHeartRate: Boolean = true,
    val truSleep: Boolean = true,
    val autoSpo2: Boolean = true,
    /**
     * The band's own stress measuring, which needs a calibration ([HuaweiStressCalibration]) and so
     * is no plain setting ([settings] leaves it out); null until the wearer chooses, and the band
     * is then told nothing, as one set up by the vendor's app may be measuring already.
     */
    val autoStress: Boolean? = null,
    /** Beats a minute at rest above which the band alerts; null for no alert. */
    val highHeartRateAlert: Int? = null,
    val lowHeartRateAlert: Int? = null,
    /** Oxygen saturation, percent, below which the band alerts; null for no alert. */
    val lowSpo2Alert: Int? = null,
    val activityReminder: HuaweiActivityReminder? = null,
    val disconnectAlert: Boolean = false,
    val raiseToWake: Boolean = true,
    val wearLeft: Boolean = true,
) {
    /** The messages that carry these choices, each to be sent where the band takes it. */
    fun settings(): List<HuaweiSetting> = listOf(
        HuaweiBandSettings.autoHeartRate(autoHeartRate),
        HuaweiBandSettings.truSleep(truSleep),
        HuaweiBandSettings.autoSpo2(autoSpo2),
        HuaweiBandSettings.highHeartRateAlert(highHeartRateAlert),
        HuaweiBandSettings.lowHeartRateAlert(lowHeartRateAlert),
        HuaweiBandSettings.lowSpo2Alert(lowSpo2Alert),
        HuaweiBandSettings.activityReminder(activityReminder),
        HuaweiBandSettings.disconnectAlert(disconnectAlert),
        HuaweiBandSettings.raiseToWake(raiseToWake),
        HuaweiBandSettings.wearSide(wearLeft),
    )

    /** One line, as the store keeps it: `name=value` pairs; a name it does not know is skipped when read. */
    fun encode(): String = listOf(
        "hr" to autoHeartRate.flag(),
        "trusleep" to truSleep.flag(),
        "spo2" to autoSpo2.flag(),
        "stress" to autoStress?.flag().orEmpty(),
        "hr_high" to highHeartRateAlert?.toString().orEmpty(),
        "hr_low" to lowHeartRateAlert?.toString().orEmpty(),
        "spo2_low" to lowSpo2Alert?.toString().orEmpty(),
        "sitting" to activityReminder?.let { "${it.intervalMinutes},${it.start},${it.end},${HuaweiAlarms.dayBits(it.days)}" }.orEmpty(),
        "disconnect" to disconnectAlert.flag(),
        "raise" to raiseToWake.flag(),
        "left" to wearLeft.flag(),
    ).joinToString(";") { (name, value) -> "$name=$value" }

    companion object {
        /** The [encode]d choices, each one unreadable or missing left at its default. */
        fun decode(text: String?): HuaweiChoices {
            val values = text.orEmpty().split(';').mapNotNull { pair ->
                pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
            }.toMap()
            val defaults = HuaweiChoices()
            fun flag(name: String, default: Boolean) = when (values[name]) {
                "1" -> true
                "0" -> false
                else -> default
            }
            fun number(name: String, default: Int?) = if (name in values) values[name]?.toIntOrNull() else default
            return HuaweiChoices(
                autoHeartRate = flag("hr", defaults.autoHeartRate),
                truSleep = flag("trusleep", defaults.truSleep),
                autoSpo2 = flag("spo2", defaults.autoSpo2),
                autoStress = when (values["stress"]) {
                    "1" -> true
                    "0" -> false
                    else -> null
                },
                highHeartRateAlert = number("hr_high", defaults.highHeartRateAlert),
                lowHeartRateAlert = number("hr_low", defaults.lowHeartRateAlert),
                lowSpo2Alert = number("spo2_low", defaults.lowSpo2Alert),
                activityReminder = values["sitting"]?.let(::reminder),
                disconnectAlert = flag("disconnect", defaults.disconnectAlert),
                raiseToWake = flag("raise", defaults.raiseToWake),
                wearLeft = flag("left", defaults.wearLeft),
            )
        }

        private fun reminder(text: String): HuaweiActivityReminder? {
            val parts = text.split(',')
            if (parts.size != 4) return null
            return runCatching {
                HuaweiActivityReminder(parts[0].toInt(), LocalTime.parse(parts[1]), LocalTime.parse(parts[2]), HuaweiAlarms.days(parts[3].toInt()))
            }.getOrNull()
        }

        private fun Boolean.flag(): String = if (this) "1" else "0"
    }
}

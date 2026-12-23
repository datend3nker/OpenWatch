package tech.mmarca.openwatch.devices.huawei

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/** One setting as the band takes it: the command it goes under, and its body. */
public class HuaweiSetting(public val serviceId: Int, public val commandId: Int, public val body: HuaweiTlv) {
    public fun isOf(serviceId: Int, commandId: Int): Boolean = this.serviceId == serviceId && this.commandId == commandId
}

/** The wearer's body as the band uses it for distance and calories; null where not known. */
public class HuaweiBody(
    public val heightCm: Int?,
    public val weightKg: Double?,
    public val birthDate: LocalDate?,
    public val age: Int?,
    /** True female, false male, null not said. */
    public val female: Boolean?,
)

/**
 * The settings a band takes from the phone, each a message of its own, and which the band has
 * ([supported]). Written only: a band does not say what it is set to, so the phone keeps them.
 */
public object HuaweiBandSettings {
    private const val CONFIG = 0x01
    private const val FITNESS = 0x07
    private const val LOCALE = 0x0C
    private const val DISCONNECT = 0x0B

    public const val DATE_FORMAT: Int = 0x04
    public const val RAISE_TO_WAKE: Int = 0x09
    public const val WEAR_SIDE: Int = 0x1A
    public const val STEP_GOAL: Int = 0x01
    public const val USER_INFO: Int = 0x02
    public const val ACTIVITY_REMINDER: Int = 0x07
    public const val TRU_SLEEP: Int = 0x16
    public const val AUTO_HEART_RATE: Int = 0x17
    public const val HIGH_HEART_RATE_ALERT: Int = 0x1D
    public const val LOW_HEART_RATE_ALERT: Int = 0x22
    public const val AUTO_SPO2: Int = 0x24
    public const val LOW_SPO2_ALERT: Int = 0x25
    public const val LANGUAGE: Int = 0x01
    public const val DISCONNECT_ALERT: Int = 0x03

    /**
     * The settings a wearer may have sent though the band does not list them:
     * automatic heart rate and blood oxygen, which some bands take unlisted.
     * All of the fitness service ([FORCIBLE_SERVICE]).
     */
    public val FORCIBLE: Set<Int> = setOf(AUTO_HEART_RATE, AUTO_SPO2)
    public const val FORCIBLE_SERVICE: Int = FITNESS

    private const val UNKNOWN_SEX_BIT = 0x57
    private const val PRECISE_WEIGHT_BIT = 0xB3
    private const val DEFAULT_HEIGHT_CM = 175
    private const val DEFAULT_WEIGHT_KG = 65.0
    private const val WALK_STRIDE = 0.42
    private const val RUN_STRIDE = 0.83

    /** Whether the band takes [setting]. */
    public fun supported(setting: HuaweiSetting, capabilities: HuaweiCapabilities): Boolean =
        capabilities.supports(setting.serviceId, setting.commandId)

    /** The wearer's height, weight, age, birthday and sex, and the stride lengths the band works out from the height. */
    public fun userInfo(body: HuaweiBody, capabilities: HuaweiCapabilities): HuaweiSetting {
        val height = body.heightCm?.takeIf { it > 0 } ?: DEFAULT_HEIGHT_CM
        val weight = body.weightKg?.takeIf { it > 0 } ?: DEFAULT_WEIGHT_KG
        return HuaweiSetting(
            FITNESS,
            USER_INFO,
            huaweiTlv {
                byte(0x01, height)
                byte(0x02, weight.toInt())
                byte(0x03, body.age ?: 0)
                body.birthDate?.let { int(0x04, (it.year shl 16) or (it.monthValue shl 8) or it.dayOfMonth) }
                when (body.female) {
                    true -> byte(0x05, FEMALE)
                    false -> byte(0x05, MALE)
                    null -> if (capabilities.expands(UNKNOWN_SEX_BIT)) byte(0x05, SEX_UNKNOWN)
                }
                byte(0x06, (WALK_STRIDE * height).roundToInt())
                byte(0x07, (RUN_STRIDE * height).roundToInt())
                if (capabilities.expands(PRECISE_WEIGHT_BIT)) int(0x0B, (weight * 100).roundToInt())
            },
        )
    }

    /** The daily step goal. */
    public fun stepGoal(steps: Int): HuaweiSetting = HuaweiSetting(
        FITNESS,
        STEP_GOAL,
        huaweiTlv {
            child(0x81) {
                child(0x82) {
                    byte(0x03, 1)
                    byte(0x04, 0)
                    int(0x05, steps)
                }
            }
        },
    )

    /** The band's language, as a language tag such as "en-GB", and metric or imperial units. */
    public fun language(languageTag: String, imperial: Boolean): HuaweiSetting =
        HuaweiSetting(LOCALE, LANGUAGE, huaweiTlv {
            string(0x01, languageTag)
            byte(0x02, if (imperial) 1 else 0)
        })

    /** How the band writes the date (year, month or day first) and the time (12 or 24 hours). */
    public fun dateFormat(order: HuaweiDateOrder, hours24: Boolean): HuaweiSetting =
        HuaweiSetting(CONFIG, DATE_FORMAT, huaweiTlv {
            child(0x81) {
                byte(0x02, order.code)
                byte(0x03, if (hours24) 2 else 1)
            }
        })

    public fun raiseToWake(on: Boolean): HuaweiSetting = HuaweiSetting(CONFIG, RAISE_TO_WAKE, huaweiTlv { bool(0x01, on) })

    public fun wearSide(left: Boolean): HuaweiSetting = HuaweiSetting(CONFIG, WEAR_SIDE, huaweiTlv { byte(0x01, if (left) 1 else 0) })

    public fun truSleep(on: Boolean): HuaweiSetting = HuaweiSetting(FITNESS, TRU_SLEEP, huaweiTlv { bool(0x01, on) })

    public fun autoHeartRate(on: Boolean): HuaweiSetting = HuaweiSetting(FITNESS, AUTO_HEART_RATE, huaweiTlv { bool(0x01, on) })

    public fun autoSpo2(on: Boolean): HuaweiSetting = HuaweiSetting(FITNESS, AUTO_SPO2, huaweiTlv { bool(0x01, on) })

    /** An alert above [bpm] beats a minute at rest, or none. */
    public fun highHeartRateAlert(bpm: Int?): HuaweiSetting = threshold(HIGH_HEART_RATE_ALERT, bpm)

    /** An alert below [bpm] beats a minute, or none. */
    public fun lowHeartRateAlert(bpm: Int?): HuaweiSetting = threshold(LOW_HEART_RATE_ALERT, bpm)

    /** An alert below [percent] oxygen saturation, or none. */
    public fun lowSpo2Alert(percent: Int?): HuaweiSetting = threshold(LOW_SPO2_ALERT, percent)

    /** A nudge after sitting still for [intervalMinutes], between [start] and [end] on [days]; null for none. */
    public fun activityReminder(reminder: HuaweiActivityReminder?): HuaweiSetting {
        val shown = reminder ?: HuaweiActivityReminder.OFF
        return HuaweiSetting(FITNESS, ACTIVITY_REMINDER, huaweiTlv {
            child(0x81) {
                bool(0x02, reminder != null)
                byte(0x03, shown.intervalMinutes)
                bytes(0x04, byteArrayOf(shown.start.hour.toByte(), shown.start.minute.toByte()))
                bytes(0x05, byteArrayOf(shown.end.hour.toByte(), shown.end.minute.toByte()))
                byte(0x06, HuaweiAlarms.dayBits(shown.days))
            }
        })
    }

    /** The band buzzes when its link to the phone drops. */
    public fun disconnectAlert(on: Boolean): HuaweiSetting = HuaweiSetting(DISCONNECT, DISCONNECT_ALERT, huaweiTlv { bool(0x01, on) })

    private fun threshold(commandId: Int, value: Int?): HuaweiSetting = HuaweiSetting(FITNESS, commandId, huaweiTlv {
        bool(0x01, value != null)
        value?.let { byte(0x02, it) }
    })

    private const val MALE = 1
    private const val FEMALE = 2
    private const val SEX_UNKNOWN = 3
}

/** The order a band writes a date in. */
public enum class HuaweiDateOrder(internal val code: Int) { YEAR_FIRST(1), MONTH_FIRST(2), DAY_FIRST(3) }

/** The sitting reminder: every [intervalMinutes] still, between [start] and [end], on [days]. */
public data class HuaweiActivityReminder(
    val intervalMinutes: Int,
    val start: LocalTime,
    val end: LocalTime,
    val days: Set<DayOfWeek>,
) {
    public companion object {
        /** What an off reminder still carries, as the vendor's app fills it. */
        public val OFF: HuaweiActivityReminder =
            HuaweiActivityReminder(60, LocalTime.of(8, 0), LocalTime.of(22, 0), DayOfWeek.entries.toSet())
    }
}

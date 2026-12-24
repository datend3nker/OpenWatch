package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import kotlin.reflect.KClass

/** A band's day as tests hand it out: one frame of three minutes. */
object HuaweiDayTestData {

    fun write(type: KClass<out Record>): String = HealthPermission.getWritePermission(type)

    val ALL_WRITES: Set<String> = listOf(
        StepsRecord::class, DistanceRecord::class, ActiveCaloriesBurnedRecord::class,
        HeartRateRecord::class, OxygenSaturationRecord::class, RestingHeartRateRecord::class,
        androidx.health.connect.client.records.SleepSessionRecord::class,
        androidx.health.connect.client.records.RespiratoryRateRecord::class,
        androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord::class,
        androidx.health.connect.client.records.BloodPressureRecord::class,
        androidx.health.connect.client.records.ExerciseSessionRecord::class,
        androidx.health.connect.client.records.Vo2MaxRecord::class,
    ).map(::write).toSet()

    /**
     * Makes [band] hold one frame from [base]: a walking minute (steps, calories, distance and
     * heart rate), a minute with the heart rate, the oxygen saturation and the resting heart
     * rate, and a walking minute without the heart rate.
     */
    fun answerMinutes(band: FakeHuaweiBand, base: Long) {
        band.commands[0x07 to 0x0A] = { huaweiTlv { child(0x81) { short(0x02, 1) } } }
        band.commands[0x07 to 0x0B] = {
            huaweiTlv {
                child(0x81) {
                    short(0x02, 0)
                    int(0x03, base.toInt())
                    minute(0, "4E" + "0064" + "0BB8" + "004B" + "48")
                    minute(1, "C0" + "03" + "46" + "61" + "3C")
                    minute(2, "0E" + "0050" + "09C4" + "003C")
                }
            }
        }
    }

    private fun HuaweiTlvBuilder.minute(offset: Int, hex: String) = child(0x84) {
        byte(0x05, offset)
        bytes(0x06, ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() })
    }
}

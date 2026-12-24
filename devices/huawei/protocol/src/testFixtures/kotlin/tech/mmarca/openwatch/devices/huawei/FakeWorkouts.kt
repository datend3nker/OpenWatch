package tech.mmarca.openwatch.devices.huawei

/**
 * A workout the simulated band keeps: its totals' figures and its samples (heart rate, speed in
 * dm/s, step rate); [hasRoute] when its listing says it kept a route (served as a file, [serveFiles]).
 */
public class FakeWorkout(
    public val number: Int,
    public val start: Long,
    public val end: Long,
    public val type: Int,
    public val kilocalories: Int,
    public val distanceMeters: Int,
    public val steps: Int,
    public val samples: List<Triple<Int, Int, Int>>,
    public val interval: Int = 5,
    public val hasRoute: Boolean = false,
)

/**
 * Makes [this] band answer for its workouts as a band does: the listing (every workout with any part
 * in the range, failing for one longer than [maxListSpan], so the phone halves it), the totals and the samples, in blocks of
 * [perBlock].
 */
public fun FakeHuaweiBand.answerWorkouts(workouts: List<FakeWorkout>, perBlock: Int = 3, maxListSpan: Long = Long.MAX_VALUE) {
    fun blocks(workout: FakeWorkout) = workout.samples.chunked(perBlock)
    commands[0x17 to 0x07] = { asked ->
        val range = asked.child(0x81)!!
        val from = range.long(0x03)!!
        val to = range.long(0x04)!!
        if (to - from > maxListSpan) {
            huaweiTlv { int(0x7F, 0x0001E079) }
        } else {
            val listed = workouts.filter { it.end >= from && it.start <= to }
            huaweiTlv {
                child(0x81) {
                    short(0x02, listed.size)
                    for (workout in listed) {
                        child(0x85) {
                            short(0x06, workout.number)
                            short(0x07, blocks(workout).size)
                            short(0x08, 0)
                            if (workout.hasRoute) byte(0x0E, 1)
                        }
                    }
                }
            }
        }
    }
    commands[0x17 to 0x15] = { huaweiTlv { int(0x01, 2) } }
    commands[0x17 to 0x08] = { asked ->
        val workout = workouts.first { it.number == asked.child(0x81)!!.int(0x02) }
        huaweiTlv {
            child(0x81) {
                short(0x02, workout.number)
                int(0x04, workout.start.toInt())
                int(0x05, workout.end.toInt())
                int(0x06, workout.kilocalories)
                int(0x07, workout.distanceMeters)
                int(0x08, workout.steps)
                int(0x0B, 125)
                bytes(0x0C, byteArrayOf(90, 160.toByte()))
                int(0x10, 45 * 65536 / 35 * 10)
                int(0x12, (workout.end - workout.start).toInt())
                byte(0x14, workout.type)
            }
        }
    }
    commands[0x17 to 0x0A] = { asked ->
        val body = asked.child(0x81)!!
        val workout = workouts.first { it.number == body.int(0x02) }
        val index = body.int(0x03)!!
        val block = blocks(workout)[index]
        val first = workout.start + index * perBlock * workout.interval
        val header = byteArrayOf(
            0, workout.number.toByte(), 0, index.toByte(),
            (first shr 24).toByte(), (first shr 16).toByte(), (first shr 8).toByte(), first.toByte(),
            workout.interval.toByte(), 0, block.size.toByte(), 4, 0, 0x07,
        )
        val data = block.flatMap { (heartRate, speed, stepRate) -> listOf(heartRate.toByte(), (speed shr 8).toByte(), speed.toByte(), stepRate.toByte()) }
        huaweiTlv {
            child(0x81) {
                short(0x02, workout.number)
                short(0x03, index)
                bytes(0x04, header)
                bytes(0x05, data.toByteArray())
            }
        }
    }
}

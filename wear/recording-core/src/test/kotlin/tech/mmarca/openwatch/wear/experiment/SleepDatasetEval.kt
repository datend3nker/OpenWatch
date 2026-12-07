package tech.mmarca.openwatch.wear.experiment

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assume.assumeTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.WearNight
import tech.mmarca.healthcalculations.insights.WearSleepEstimator
import tech.mmarca.healthcalculations.model.SleepMinuteKind
import tech.mmarca.healthcalculations.model.WearMinuteFlags
import tech.mmarca.healthcalculations.model.WearSleepMinute
import tech.mmarca.openwatch.wear.MinuteAggregator
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * The first step of the sleep stage model's training (health-calculations, tools/sleep-stage-model): runs
 * labelled datasets and the watch's own nights through the watch's real MinuteAggregator and the shared
 * estimator, and writes their minutes and the estimator's stages as CSV.
 * - sleep-accel (Walch 2019, PhysioNet): SLEEP_ACCEL_DIR, the unzipped dataset.
 * - DREAMT (PhysioNet, restricted): DREAMT_COMPACT_DIR, the nights fetch_dreamt.sh compacted.
 * - the watch's nights: WATCH_SM_LINES, its `SM` lines one per line.
 * Each test is skipped without its variable, so CI never runs them.
 * Run: SLEEP_ACCEL_DIR=... WATCH_SM_LINES=... SLEEP_EVAL_OUT=... ./gradlew :wear:recording-core:test --tests '*SleepDatasetEval*'
 */
class SleepDatasetEval {

    private enum class Variant { FULL, MOTION_ONLY, HR_ONLY }

    @Test
    fun evaluate() {
        val dir = System.getenv("SLEEP_ACCEL_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val out = File(System.getenv("SLEEP_EVAL_OUT") ?: "/tmp/sleep-eval")
        out.mkdirs()
        val subjects = File(dir, "labels").listFiles()!!.map { it.name.substringBefore("_") }.sorted()
        val epochsCsv = StringBuilder("subject,variant,t,truth,pred\n")
        val minutesCsv = StringBuilder("subject,t,movement,bpm,hrSd,zDelta,zMin,zMax,sd0,sd1,sd2\n")
        for (subject in subjects) {
            val labels = readLabels(File(dir, "labels/${subject}_labeled_sleep.txt"))
            val accel = readAccel(File(dir, "motion/${subject}_acceleration.txt"))
            val hr = readHr(File(dir, "heart_rate/${subject}_heartrate.txt"))
            if (labels.isEmpty() || accel.isEmpty()) continue
            for (variant in Variant.values()) {
                val rows = aggregate(accel, hr, variant)
                if (variant == Variant.FULL) {
                    for (r in rows) minutesCsv.append("$subject,${(r.time.epochSecond - ANCHOR)},${r.movement},${r.heartRate ?: ""},${r.heartRateSd ?: ""},${r.zAngleDelta ?: ""},${r.zAngleMin ?: ""},${r.zAngleMax ?: ""},${r.sdG[0]},${r.sdG[1]},${r.sdG[2]}\n")
                }
                val night = WearSleepEstimator.estimate(rows)
                for ((t, truth) in labels) {
                    val at = Instant.ofEpochSecond(ANCHOR + t + 15)
                    val pred = night?.session?.stages?.firstOrNull { !at.isBefore(it.start) && at.isBefore(it.end) }?.stage
                    val code = when (pred) {
                        null, EstimatedStage.AWAKE -> "W"
                        EstimatedStage.LIGHT -> "L"
                        EstimatedStage.DEEP -> "D"
                        EstimatedStage.REM -> "R"
                        EstimatedStage.UNKNOWN -> "U"
                    }
                    epochsCsv.append("$subject,$variant,$t,$truth,$code\n")
                }
            }
        }
        File(out, "epochs.csv").writeText(epochsCsv.toString())
        File(out, "minutes.csv").writeText(minutesCsv.toString())
    }

    /** The watch's own `SM` lines: the current estimator per night, and every minute's features for the model. */
    @Test
    fun watchNights() {
        val file = System.getenv("WATCH_SM_LINES")?.let(::File)
        assumeTrue(file != null && file.isFile)
        val out = File(System.getenv("SLEEP_EVAL_OUT") ?: "/tmp/sleep-eval")
        out.mkdirs()
        val rows = file!!.readLines().mapNotNull(WearLinkProtocol::parseSleepMinute).map(::toDomain).sortedBy { it.time }
        val offset = rows.last().zoneOffset
        val csv = StringBuilder("night,t,movement,bpm,hrSd,zDelta,zMin,zMax,sd0,sd1,sd2,n,kind,current,onset,end,bed,bedEnd\n")
        val first = rows.first().time.atOffset(offset).toLocalDate()
        val last = rows.last().time.atOffset(offset).toLocalDate()
        var night = first
        while (!night.isAfter(last)) {
            val minutes = WearNight.minutesOf(rows, night, offset)
            val estimate = WearNight.estimate(rows, night, offset)
            if (estimate != null) {
                val s = estimate.session
                for (r in minutes) {
                    val stage = s.stages.firstOrNull { !r.time.isBefore(it.start) && r.time.isBefore(it.end) }?.stage?.name ?: "NONE"
                    csv.append("$night,${r.time.epochSecond},${r.movement},${r.heartRate ?: ""},${r.heartRateSd ?: ""},${r.zAngleDelta ?: ""},${r.zAngleMin ?: ""},${r.zAngleMax ?: ""},${r.sdG[0]},${r.sdG[1]},${r.sdG[2]},${r.sampleCount},${r.kind},$stage,${s.onset.epochSecond},${s.end.epochSecond},${estimate.bedTime.epochSecond},${estimate.bedTimeEnd.epochSecond}\n")
                }
            }
            night = night.plusDays(1)
        }
        File(out, "watch-minutes.csv").writeText(csv.toString())
    }

    /**
     * DREAMT (Empatica E4, PhysioNet; compacted to 5 Hz beforehand): the same minutes and epochs as
     * [evaluate]. The E4's axes point as Android's do; its 1 Hz heart rate is fed every 10 s, as the
     * watch records it at night.
     */
    @Test
    fun dreamt() {
        val dir = System.getenv("DREAMT_COMPACT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val out = File(System.getenv("SLEEP_EVAL_OUT") ?: "/tmp/sleep-eval")
        out.mkdirs()
        val epochsCsv = StringBuilder("subject,variant,t,truth,pred\n")
        val minutesCsv = StringBuilder("subject,t,movement,bpm,hrSd,zDelta,zMin,zMax,sd0,sd1,sd2\n")
        val files = dir!!.listFiles { f -> f.name.matches(Regex("S\\d+\\.csv")) }!!.sortedBy { it.name }
        for (file in files) {
            val subject = file.name.removeSuffix(".csv")
            val accel = ArrayList<DoubleArray>()
            val hr = ArrayList<Pair<Double, Int>>()
            val labels = ArrayList<Pair<Long, Int>>()
            var nextHr = Double.NEGATIVE_INFINITY
            var nextEpoch = 0.0
            file.useLines { lines ->
                for (line in lines.drop(1)) {
                    val p = line.split(',')
                    val t = p[0].toDoubleOrNull() ?: continue
                    accel += doubleArrayOf(t, p[1].toDouble(), p[2].toDouble(), p[3].toDouble())
                    val bpm = p[5].toDoubleOrNull()
                    if (bpm != null && t >= nextHr) {
                        hr += t to bpm.toInt()
                        nextHr = t + 10.0
                    }
                    if (t >= nextEpoch) {
                        val code = when (p[7]) { "W" -> 0; "N1" -> 1; "N2" -> 2; "N3" -> 3; "R" -> 5; else -> -1 }
                        labels += nextEpoch.toLong() to code
                        nextEpoch += 30.0
                    }
                }
            }
            if (accel.isEmpty()) continue
            for (variant in Variant.values()) {
                val rows = aggregate(accel, hr, variant, negate = false)
                if (variant == Variant.FULL) {
                    for (r in rows) minutesCsv.append("$subject,${(r.time.epochSecond - ANCHOR)},${r.movement},${r.heartRate ?: ""},${r.heartRateSd ?: ""},${r.zAngleDelta ?: ""},${r.zAngleMin ?: ""},${r.zAngleMax ?: ""},${r.sdG[0]},${r.sdG[1]},${r.sdG[2]}\n")
                }
                val night = WearSleepEstimator.estimate(rows)
                for ((t, truth) in labels) {
                    val at = Instant.ofEpochSecond(ANCHOR + t + 15)
                    val code = when (night?.session?.stages?.firstOrNull { !at.isBefore(it.start) && at.isBefore(it.end) }?.stage) {
                        null, EstimatedStage.AWAKE -> "W"
                        EstimatedStage.LIGHT -> "L"
                        EstimatedStage.DEEP -> "D"
                        EstimatedStage.REM -> "R"
                        EstimatedStage.UNKNOWN -> "U"
                    }
                    epochsCsv.append("$subject,$variant,$t,$truth,$code\n")
                }
            }
        }
        File(out, "dreamt-epochs.csv").writeText(epochsCsv.toString())
        File(out, "dreamt-minutes.csv").writeText(minutesCsv.toString())
    }

    /** CoreMotion reports the negative of Android's acceleration ([negate]); resampled to the watch's 5 Hz. */
    private fun aggregate(accel: List<DoubleArray>, hr: List<Pair<Double, Int>>, variant: Variant, negate: Boolean = true): List<WearSleepMinute> {
        val useHr = variant != Variant.MOTION_ONLY
        val aggregator = MinuteAggregator({ 0 }, { useHr })
        val start = accel.first()[0]
        val end = accel.last()[0]
        var next = start
        var hrIndex = hr.indexOfFirst { it.first >= start }.let { if (it < 0) hr.size else it }
        val rows = ArrayList<WearLinkProtocol.SleepMinute>()
        for (sample in accel) {
            val t = sample[0]
            if (t < next) continue
            next = t + 0.2
            val ms = ((ANCHOR + t) * 1000).toLong()
            while (useHr && hrIndex < hr.size && hr[hrIndex].first <= t) {
                aggregator.onHeartRate(((ANCHOR + hr[hrIndex].first) * 1000).toLong(), hr[hrIndex].second)
                hrIndex++
            }
            if (variant == Variant.HR_ONLY) aggregator.onAcceleration(ms, 0.0, 0.0, 1.0)
            else if (negate) aggregator.onAcceleration(ms, -sample[1], -sample[2], -sample[3])
            else aggregator.onAcceleration(ms, sample[1], sample[2], sample[3])
            rows += aggregator.close(ms)
        }
        rows += aggregator.close(((ANCHOR + end + 600) * 1000).toLong())
        val revised = aggregator.revisions().associateBy { it.epochMillis }
        return rows.map { revised[it.epochMillis] ?: it }.map(::toDomain)
    }

    private fun toDomain(m: WearLinkProtocol.SleepMinute) = WearSleepMinute(
        time = Instant.ofEpochMilli(m.epochMillis),
        zoneOffset = ZoneOffset.ofTotalSeconds(m.offsetSeconds),
        kind = when (m.kind) {
            WearLinkProtocol.MinuteKind.RAW -> SleepMinuteKind.RAW
            WearLinkProtocol.MinuteKind.AWAKE -> SleepMinuteKind.AWAKE
            WearLinkProtocol.MinuteKind.UNMEASURABLE -> SleepMinuteKind.UNMEASURABLE
        },
        flags = WearMinuteFlags(m.flags),
        sampleCount = m.sampleCount,
        movement = m.movement,
        heartRate = m.bpm?.toFloat(),
        heartRateSd = m.heartRateSd,
        heartRateSamples = m.heartRateSamples,
        meanG = FloatArray(3) { m.meanMilliG[it] / 1000f },
        sdG = FloatArray(3) { m.sdMilliG[it] / 1000f },
        zAngleMin = m.zAngleMin?.toFloat(),
        zAngleMax = m.zAngleMax?.toFloat(),
        zAngleDelta = m.zAngleDelta,
    )

    private fun readLabels(file: File) = file.readLines().mapNotNull { line ->
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 2) null else p[0].toDouble().toLong() to p[1].toInt()
    }

    /** Streamed and thinned to the watch's 5 Hz on the way in; the raw files are tens of MB. */
    private fun readAccel(file: File): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var next = Double.NEGATIVE_INFINITY
        file.useLines { lines ->
            for (line in lines) {
                val p = line.trim().split(' ')
                if (p.size < 4) continue
                val t = p[0].toDoubleOrNull() ?: continue
                if (t < next) continue
                next = t + 0.2
                out += doubleArrayOf(t, p[1].toDouble(), p[2].toDouble(), p[3].toDouble())
            }
        }
        return out
    }

    private fun readHr(file: File) = file.readLines().mapNotNull { line ->
        val p = line.trim().split(Regex("[\\s,]+"))
        if (p.size < 2) null else p[0].toDouble() to p[1].toDouble().toInt()
    }.sortedBy { it.first }

    private companion object {
        /** PSG start placed at 23:00 UTC, offset 0: the dataset has only relative times. */
        val ANCHOR = Instant.parse("2020-01-01T23:00:00Z").epochSecond
    }
}

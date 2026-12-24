package tech.mmarca.openwatch.devices.huawei

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The ten figures a Huawei band's stress score is worked out from, out of about a minute of
 * heartbeats: how the beats spread around their commonest length, how the heart rate and the
 * beat-to-beat steps vary, and how the variation splits between slow and fast rhythms. Kept to
 * the reference arithmetic step for step: every `Float` and `Double` here is where it has a
 * `float` and a `double`, and the order of the operations is its order, so the same beats give
 * the same bits. The band takes the
 * figures back with the score, so none of it is to be tidied.
 *
 * The slow and fast rhythms are [HuaweiStressSpectrum]'s; the score is [HuaweiStressScore]'s.
 */
public object HuaweiStressHrv {

    /**
     * The ten figures of a measurement: [rri] the beats' lengths in milliseconds, [sqi] the
     * quality the band gave each (100 is a good one), [seconds] how long it measured for. In
     * order: the count of beats in the commonest 20 ms band, the heart rate's deviation, the
     * beats' range, the very slow rhythms' share of the power in percent, the root mean square
     * of the steps between beats, the commonest band, the steps' variation against the beats'
     * own, the fast rhythms' power, the slow rhythms' power and their share in percent; null
     * where the beats are too few, too poor or outside what the band's own algorithm takes.
     */
    public fun features(rri: List<Int>, sqi: List<Int>, seconds: Int): FloatArray? {
        if (seconds <= 50 || seconds >= 70) return null
        if (rri.size < 30 || rri.size > 210 || rri.size > sqi.size) return null

        val good = ArrayList<Int>()
        val goodSums = ArrayList<Int>()
        var sum = 0
        for (i in rri.indices) {
            sum = sum + rri[i]
            if (sqi[i] == 100) {
                good.add(rri[i])
                goodSums.add(sum)
            }
        }
        if (good.isEmpty() || good.size < 30) return null

        var total = 0
        var validCount = 0
        val beats = IntArray(good.size)
        val sums = IntArray(goodSums.size)
        for (i in good.indices) {
            beats[i] = good[i]
            sums[i] = goodSums[i]
            if (beats[i] >= 400 && beats[i] <= 1400) {
                total += beats[i]
                validCount += 1
            }
        }
        if (sums[sums.size - 1] > 65000) return null
        if (validCount == 0 || total == 0) return null

        val quality = (60.0f / ((total.toFloat() / validCount.toFloat()) / 1000.0f)) * (seconds.toFloat() / 60.0f)
        if (quality.toDouble() < 0.2) return null

        return hrv(beats, sums)
    }

    /** The figures of the good beats, where each is inside the range the band's algorithm takes. */
    private fun hrv(beats: IntArray, sums: IntArray): FloatArray? {
        val outliers = ByteArray(beats.size)
        val first = markOutliers(beats, outliers)
        if (first < 0 || first > beats.size) return null

        val time = timeDomain(beats, first, outliers) ?: return null
        val spectrum = HuaweiStressSpectrum.of(beats, sums, first, outliers) ?: return null

        val pVlf = ((spectrum.vlfPsd / spectrum.lfHfVlfTotalPsd).toDouble() * 100.0).toFloat()
        val pLf = ((spectrum.lfPsd / spectrum.lfHfVlfTotalPsd).toDouble() * 100.0).toFloat()

        val isMedianNniInRange = time.medianNniCount >= 0 && time.medianNniCount <= 600
        val isSdHrInRange = time.sdHr.toDouble() >= 1.0 && time.sdHr.toDouble() <= 20.0
        val isRangeNniInRange = time.rangeNni >= 0 && time.rangeNni <= 1000
        val isRmsSdInRange = time.rmsSd.toDouble() >= 0.0 && time.rmsSd.toDouble() <= 200.0
        val isNormVarInRange = time.normVar.toDouble() >= 0.0 && time.normVar.toDouble() <= 2.0
        val isPVlfInRange = pVlf.toDouble() >= 0.0 && pVlf.toDouble() <= 100.0
        val isMedianNniValueInRange = time.medianNni >= 300 && time.medianNni <= 1500

        if (isMedianNniInRange && isSdHrInRange && isRangeNniInRange &&
            isRmsSdInRange && isMedianNniValueInRange && isNormVarInRange && isPVlfInRange
        ) {
            val result = FloatArray(10)
            result[0] = time.medianNniCount.toFloat()
            result[1] = time.sdHr
            result[2] = time.rangeNni.toFloat()
            result[3] = pVlf
            result[4] = time.rmsSd
            result[5] = time.medianNni.toFloat()
            result[6] = time.normVar
            result[7] = spectrum.hfPsd
            result[8] = spectrum.lfPsd
            result[9] = pLf
            return result
        }
        return null
    }

    /**
     * Marks in [outliers] the beats to leave out: one of 400 ms or less or 1400 ms or more, one
     * more than a fifth away from the mean of the rest, and one a fifth or more away from the
     * beat before it (the beat before being the last one not yet marked, kept or not by this
     * last pass). The index of the first beat near the mean, or -1 where there is none.
     */
    private fun markOutliers(beats: IntArray, outliers: ByteArray): Int {
        var dataSum = 0
        var outlierCount = 0
        for (i in beats.indices) {
            if (beats[i] <= 400 || beats[i] >= 1400) {
                outliers[i] = 1
                outlierCount++
            } else {
                dataSum = dataSum + beats[i]
            }
        }
        if (beats.size == outlierCount) return -1

        var firstNotOutlierIndex = -1
        val averageValue = dataSum.toFloat() / (beats.size - outlierCount).toFloat()
        for (i in beats.indices) {
            if (outliers[i].toInt() == 0) {
                val currentRri = beats[i].toFloat()
                if (currentRri.toDouble() <= averageValue.toDouble() * 1.2 && currentRri.toDouble() >= averageValue.toDouble() * 0.8) {
                    if (firstNotOutlierIndex < 0) firstNotOutlierIndex = i
                } else {
                    outliers[i] = 1
                }
            }
        }
        if (firstNotOutlierIndex < 0) return -1

        var prevValue = beats[firstNotOutlierIndex]
        for (i in firstNotOutlierIndex + 1 until beats.size) {
            if (outliers[i].toInt() == 0) {
                val currentRri = beats[i].toFloat()
                if (currentRri.toDouble() <= prevValue.toDouble() * 0.8 || currentRri.toDouble() >= prevValue.toDouble() * 1.2) {
                    outliers[i] = 1
                }
                prevValue = beats[i]
            }
        }
        return firstNotOutlierIndex
    }

    /** What the beats' lengths say on their own, with no rhythm looked for. */
    private class TimeDomain(
        /** The count of beats in the commonest 20 ms band. */
        val medianNniCount: Short,
        /** The standard deviation of the heart rate, in beats a minute. */
        val sdHr: Float,
        /** The longest beat's band less the shortest's, in milliseconds. */
        val rangeNni: Short,
        /** The root mean square of the steps from a beat to the next. */
        val rmsSd: Float,
        /** Where the commonest 20 ms band starts, in milliseconds. */
        val medianNni: Short,
        /** The steps' variation against the variation of the beats' lengths. */
        val normVar: Float,
    )

    /**
     * The time-domain figures of the beats not marked in [outliers]; null with fewer than two
     * of them, where they span fifty bands of 20 ms or more, or where their lengths do not vary.
     * (The original also works out the share of steps over 50 ms, which nothing reads.)
     */
    private fun timeDomain(beats: IntArray, first: Int, outliers: ByteArray): TimeDomain? {
        var rriMax = beats[first]
        var rriMin = beats[first]
        var rriCount = 0
        var rriDiffSum = 0
        var rriDiffSqrtSum = 0
        var rriSum = 0
        var hrSum = 0f
        var previousValue = 0
        var isFirstValue = true
        for (i in beats.indices) {
            if (outliers[i].toInt() == 0 && beats[i] != 0) {
                rriSum += beats[i]
                hrSum += 60000.0f / beats[i].toFloat()
                rriMax = max(beats[i], rriMax)
                rriMin = min(beats[i], rriMin)
                if (!isFirstValue) {
                    rriCount++
                    val diff = beats[i] - previousValue
                    rriDiffSum += diff
                    rriDiffSqrtSum += diff * diff
                }
                previousValue = beats[i]
                isFirstValue = false
            }
        }
        if (rriCount == 0) return null
        val keptCount: Short = (rriCount + 1).toShort()
        val meanHr = hrSum / (rriCount + 1).toFloat()

        val rriMinBy20 = (rriMin / 20) * 20
        val rriMaxBy20 = (rriMax / 20) * 20
        val categoriesNumber = ((rriMaxBy20 - rriMinBy20) / 20) + 1
        if (categoriesNumber >= 50) return null

        val categoriesBy20 = IntArray(categoriesNumber + 1)
        // A byte a band, as the original: a count past 127 would wrap.
        val categoriesCount = ByteArray(categoriesNumber + 1)
        for (i in 0..categoriesNumber) {
            categoriesBy20[i] = rriMinBy20 + (i * 20)
        }

        var hrDiffSqrtSum = 0.0f
        var rrDiffSqrtSum = 0.0f
        val avrRr = rriSum.toFloat() / keptCount.toFloat()
        for (i in beats.indices) {
            if (outliers[i].toInt() == 0 && beats[i] != 0) {
                val rrDiff = beats[i].toFloat() - avrRr
                rrDiffSqrtSum += rrDiff * rrDiff
                val hrDiff: Double = (60000.0f.toDouble() / beats[i].toDouble()) - meanHr.toDouble()
                hrDiffSqrtSum += (hrDiff * hrDiff).toFloat()
                for (j in 0 until categoriesNumber) {
                    if (categoriesBy20[j] <= beats[i] && beats[i] < categoriesBy20[j] + 20) {
                        categoriesCount[j]++
                        break
                    }
                }
            }
        }
        val sdHr = sqrt((hrDiffSqrtSum / (rriCount + 1).toFloat()).toDouble()).toFloat()
        val rmsSd = sqrt((rriDiffSqrtSum.toFloat() / rriCount.toFloat()).toDouble()).toFloat()

        val avgDiffSqrt = (rriDiffSum * rriDiffSum).toFloat() / rriCount.toFloat()
        // 1.4142135 is the square root of two.
        val varSum = (sqrt(((rriDiffSqrtSum.toFloat() - avgDiffSqrt) / rriCount.toFloat()).toDouble()) / 1.4142135f.toDouble()).toFloat()
        val varDiff = (rrDiffSqrtSum / rriCount.toFloat()) * 2f - (varSum * varSum)
        val varDiffRoot = sqrt(varDiff.toDouble()).toFloat()
        if (varDiffRoot.toDouble() == 0.0) return null
        val normVar = varSum / varDiffRoot

        val commonest = commonestBand(categoriesCount, categoriesNumber)
        if (commonest < 0) return null
        return TimeDomain(
            medianNniCount = categoriesCount[commonest].toShort(),
            sdHr = sdHr,
            rangeNni = (rriMaxBy20 - rriMinBy20).toShort(),
            rmsSd = rmsSd,
            medianNni = categoriesBy20[commonest].toShort(),
            normVar = normVar,
        )
    }

    /**
     * The index of the band with the most beats, the middle one (rounded up) where several tie,
     * which may be a band with fewer; -1 where no band has any.
     */
    private fun commonestBand(categoriesCount: ByteArray, categoriesNumber: Int): Int {
        var sectionSum = 0
        var sectionCount = 0
        var maxValue = 0
        for (i in 0 until categoriesNumber) {
            val count = categoriesCount[i].toInt()
            if (count == 0) continue
            if (count > maxValue) {
                maxValue = count
                sectionCount = 1
                sectionSum = i
                continue
            }
            if (count == maxValue) {
                sectionCount++
                sectionSum += i
            }
        }
        if (sectionCount == 0) return -1
        return ((sectionSum.toFloat() / sectionCount.toFloat()).toDouble() + 0.5).toInt()
    }
}

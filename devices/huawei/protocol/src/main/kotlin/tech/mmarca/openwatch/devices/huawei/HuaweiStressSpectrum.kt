package tech.mmarca.openwatch.devices.huawei

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The rhythms in a minute of heartbeats, the frequency-domain half of [HuaweiStressHrv]: the
 * beats are read off at two points a second, their trend taken out, a Hanning window laid over
 * them, and a 128-point transform gives the power at each sixty-fourth of a hertz up to one
 * hertz, summed in three bands: very slow (under 0.04 Hz), slow (to 0.15 Hz) and fast (to
 * 0.4 Hz). Kept to the same rule as [HuaweiStressHrv]: the reference `float`s, `double`s
 * and order, its own transform included, since another one would round differently.
 */
internal object HuaweiStressSpectrum {

    /** The power in each band, and what the checks on it need. */
    internal class Bands {
        var vlfCount: Int = 0
        var hfCount: Int = 0
        var totalPsd: Float = 0f
        var peakPower: Float = 0f
        var peakFrequency: Float = 0f
        val vlfSamples: FloatArray = FloatArray(10)
        val hfSamples: FloatArray = FloatArray(40)

        /** The very slow rhythms' power. */
        var vlfPsd: Float = 0f

        /** The fast rhythms' power. */
        var hfPsd: Float = 0f

        /** The slow rhythms' power. */
        var lfPsd: Float = 0f

        /** The power of the three bands together. */
        var lfHfVlfTotalPsd: Float = 0f
    }

    /**
     * The bands of the beats not marked in [outliers], [sums] being each beat's time since the
     * measurement began, in milliseconds, and [first] the first beat kept; null where the beats
     * cannot be read off evenly, do not fill the window, or leave a band without power.
     */
    fun of(beats: IntArray, sums: IntArray, first: Int, outliers: ByteArray): Bands? {
        val samples = FloatArray(SAMPLES)
        val length = prepare(first, beats, sums, samples, outliers)
        if (length == 0) return null

        val bands = Bands()
        if (!powerSpectrum(samples, length)) return null
        if (!sumBands(samples, length, bands)) return null

        val peakEnd = ((bands.peakFrequency.toDouble() * 1.2) / FREQ_STEP.toDouble()).toInt()
        if ((peakEnd >= length) or (bands.totalPsd.toDouble() == 0.0)) return null

        val vlfPeakIndex = dominantPeak(bands.vlfSamples, bands.vlfCount)
        val hfPeakIndex = dominantPeak(bands.hfSamples, bands.hfCount)
        if (hfPeakIndex < 0 || vlfPeakIndex < 0) return null
        return bands
    }

    /**
     * Fills [samples] with the beats read off every half second, by a straight line between
     * the two beats around each point; the count of points, or 0 where two beats share a time
     * or the points pass the end of [samples].
     */
    private fun resample(beats: IntArray, sums: IntArray, baseValue: Float, samples: FloatArray, maxSamples: Int, outliers: ByteArray): Int {
        var targetValue = 0f
        var previousCumulative = 0f
        var lastRri = 0f
        var currIdx = 0
        var resampleIdx = 0
        for (i in beats.indices) {
            if (outliers[i].toInt() != 0) continue
            if (resampleIdx > 129) return 0
            if (currIdx == 0) {
                samples[resampleIdx] = beats[i].toFloat()
                targetValue = baseValue + 0.5f
                previousCumulative = baseValue
                lastRri = beats[i].toFloat()
                resampleIdx++
                currIdx = 1
            } else {
                val currentCumulative = (sums[i].toDouble() / 1000.0).toFloat()
                val cumulativeDelta = currentCumulative - targetValue
                if (cumulativeDelta.toDouble() >= -0.0001) {
                    if (currentCumulative == previousCumulative) return 0
                    samples[resampleIdx] = lastRri +
                        ((beats[i].toFloat() - lastRri) / (currentCumulative - previousCumulative)) *
                        (targetValue - previousCumulative)
                    resampleIdx++
                    currIdx++
                    if (currIdx == maxSamples) break
                    targetValue = baseValue + (currIdx.toFloat() * 0.5f)
                    // The original's loop counts from the index as it stood here, on its own.
                    for (j in currIdx until maxSamples) {
                        if (currentCumulative == previousCumulative || (currentCumulative - targetValue).toDouble() < -0.0001) break
                        if (resampleIdx > 129) return 0
                        samples[resampleIdx] = lastRri +
                            ((beats[i].toFloat() - lastRri) / (currentCumulative - previousCumulative)) *
                            (targetValue - previousCumulative)
                        resampleIdx++
                        currIdx++
                        if (currIdx == maxSamples) break
                        targetValue = baseValue + (currIdx.toFloat() * 0.5f)
                    }
                    lastRri = beats[i].toFloat()
                    previousCumulative = currentCumulative
                    if (currIdx == maxSamples) break
                } else if (cumulativeDelta.toDouble() < -0.0001) {
                    lastRri = beats[i].toFloat()
                    previousCumulative = currentCumulative
                }
            }
        }
        return resampleIdx
    }

    /**
     * Lays a Hanning window of [length] points over [samples]: both halves by the same factor,
     * then the middle point of an odd length. False where the length does not fit.
     */
    private fun applyHanningWindow(samples: FloatArray, maxLimit: Int, length: Int): Boolean {
        if (length >= maxLimit || length == 0 || maxLimit <= 128) return false
        val halfLength = length / 2
        if (halfLength >= maxLimit) return false
        val isLengthEven = (length % 2) == 0

        if ((length > 255 && isLengthEven) || (length > 256 && !isLengthEven)) {
            for (n in 0 until 128) {
                val angle = ((n + 1).toDouble() * 2.0 * PI) / (length + 1).toDouble()
                samples[n] = samples[n] * ((1.0 - cos(angle)) * 0.5).toFloat()
            }
            return true
        }
        if (halfLength != 0) {
            var n2 = length - 1
            for (n in 0 until halfLength) {
                val angle = ((n + 1).toDouble() * 2.0 * PI) / (length + 1).toDouble()
                val window = ((1.0 - cos(angle)) * 0.5).toFloat()
                samples[n] = samples[n] * window
                if (n2 < 0) return true
                if (length < 129) {
                    samples[n2] = samples[n2] * window
                } else if ((length - 128) <= n) {
                    samples[n2] = samples[n2] * window
                }
                n2--
            }
        }
        if (isLengthEven) return true
        val midIndex = ((length + 1) / 2) - 1
        if (midIndex >= 0 && midIndex < maxLimit) {
            val angle = ((midIndex + 1).toDouble() * 2.0 * PI) / (length + 1).toDouble()
            samples[midIndex] = (samples[midIndex].toDouble() * (1.0 - cos(angle)) * 0.5).toFloat()
            return true
        }
        return false
    }

    /**
     * Reads the beats off into [samples], takes out their straight-line trend and windows
     * them; the count of points, or 0 where any of it cannot be done.
     */
    private fun prepare(first: Int, beats: IntArray, sums: IntArray, samples: FloatArray, outliers: ByteArray): Int {
        var baseSumValue = sums[0]
        if (first > 0) baseSumValue = sums[first]
        val timeSpan = (sums[sums.size - 1] - baseSumValue).toDouble() / 1000.0

        val size = resample(beats, sums, (baseSumValue.toDouble() / 1000.0).toFloat(), samples, (timeSpan * 2.0).toInt() + 1, outliers)
        if (size == 0 || size >= samples.size) return 0

        var sumValues = 0.0f
        var sumSqrtIdx = 0
        var sumIdx = 0
        var sumIdxValues = 0.0f
        for (i in 0 until size) {
            sumIdx += i
            sumSqrtIdx += i * i
            sumValues += samples[i]
            sumIdxValues += i.toFloat() * samples[i]
        }

        val meanIndex = sumIdx.toFloat() / size.toFloat()
        val varianceTerm = sumSqrtIdx.toFloat() - (size.toFloat() * meanIndex * meanIndex)
        if (varianceTerm.toDouble() == 0.0) return 0

        val meanValue = sumValues / size.toFloat()
        val slope = (sumIdxValues - (size.toFloat() * meanIndex * meanValue)) / varianceTerm
        val intercept = meanValue - (slope * meanIndex)
        for (i in 0 until size) {
            samples[i] = samples[i] - (intercept + slope * i.toFloat())
        }

        if (!applyHanningWindow(samples, samples.size, size)) return 0
        return size
    }

    /** A stage's sums and differences of the pairs [stepSize] apart, which need no turning. */
    private fun transformComplexComponents(fftData: FloatArray, size: Int, stepSize: Int): Boolean {
        if (size >= 129) return false
        var i = 0
        while (i < size) {
            val rP1 = fftData[i * 2]
            val iP1 = fftData[(i * 2) + (stepSize * 2)]
            val rP2 = fftData[(i * 2) + 1]
            val iP2 = fftData[(i * 2) + (stepSize * 2) + 1]
            fftData[(i * 2) + (stepSize * 2)] = rP1 - iP1
            fftData[(i * 2) + (stepSize * 2) + 1] = rP2 - iP2
            fftData[i * 2] = rP1 + iP1
            fftData[(i * 2) + 1] = rP2 + iP2
            i += stepSize * 2
        }
        return true
    }

    /** A stage's other pairs, each difference turned by its angle out of [sinCos]. */
    private fun computeFftStage(stageIndex: Int, butterflyStep: Int, fftData: FloatArray, maxIndex: Int, sinCos: FloatArray): Boolean {
        if (maxIndex >= 129) return false
        var sinCosIdx = (stageIndex - 1) * 2
        for (i in 1 until butterflyStep) {
            var j = i
            while (j < maxIndex) {
                val iPCurr = fftData[(j * 2) + 1]
                val iPNext = fftData[(j * 2) + (butterflyStep * 2) + 1]
                val rPCurr = fftData[j * 2]
                val rPNext = fftData[(j * 2) + (butterflyStep * 2)]
                val rDiff = rPCurr - rPNext
                val iDiff = iPCurr - iPNext
                fftData[(j * 2) + (butterflyStep * 2)] = (sinCos[sinCosIdx] * rDiff) - (sinCos[sinCosIdx + 1] * iDiff)
                fftData[(j * 2) + (butterflyStep * 2) + 1] = (sinCos[sinCosIdx + 1] * rDiff) + (sinCos[sinCosIdx] * iDiff)
                fftData[j * 2] = rPCurr + rPNext
                fftData[(j * 2) + 1] = iPCurr + iPNext
                j += butterflyStep * 2
            }
            sinCosIdx += stageIndex * 2
        }
        return true
    }

    private fun swapComplexComponents(data: FloatArray, indexA: Int, indexB: Int) {
        val tempR = data[indexB * 2]
        val tempI = data[(indexB * 2) + 1]
        data[indexB * 2] = data[indexA * 2]
        data[(indexB * 2) + 1] = data[(indexA * 2) + 1]
        data[indexA * 2] = tempR
        data[(indexA * 2) + 1] = tempI
    }

    /**
     * The transform of [currentSize] complex points in [fftData] (real, imaginary, real, ...),
     * in place: the angles built up by repeated turning in single precision, the stages from
     * the widest pairs to the closest, then the points put back in order.
     */
    private fun performFft(fftData: FloatArray, currentSize: Int): Boolean {
        val halfSize = currentSize / 2
        val halfSize1 = halfSize - 1
        if (currentSize == 0 || (halfSize * 2) == 0) return false

        val sinCos = FloatArray(halfSize1 * 2)
        val x = PI / halfSize.toDouble()
        val cosX = cos(x).toFloat()
        val sinX = -(sin(x).toFloat())
        var cosCurr = cosX
        var sinCurr = sinX
        for (i in 0 until halfSize1) {
            sinCos[i * 2] = cosCurr
            sinCos[(i * 2) + 1] = sinCurr
            val tmp = cosCurr * sinX
            cosCurr = (cosCurr * cosX) - (sinCurr * sinX)
            sinCurr = (sinCurr * cosX) + tmp
        }

        var partitionSize = currentSize
        var butterflyStep = 1
        var stageCount = 0
        while (stageCount < currentSize) {
            partitionSize /= 2
            if (!transformComplexComponents(fftData, currentSize, partitionSize)) return false
            if (!computeFftStage(butterflyStep, partitionSize, fftData, currentSize, sinCos)) return false
            if (partitionSize == 1) break
            butterflyStep *= 2
            stageCount++
        }

        val swapBoundary = currentSize / 2
        var sIdx = 0
        for (tIdx in 1 until currentSize - 1) {
            var n1 = swapBoundary
            while (sIdx >= n1) {
                sIdx = sIdx - n1
                n1 = n1 / 2
            }
            sIdx = n1 + sIdx
            if (sIdx > tIdx) swapComplexComponents(fftData, tIdx, sIdx)
        }
        return true
    }

    /** Turns the [length] windowed points of [samples] into the power at each of 65 frequencies. */
    private fun powerSpectrum(samples: FloatArray, length: Int): Boolean {
        val maxLength = samples.size - 2
        val fftData = FloatArray(maxLength * 2)
        val curLen = min(length, maxLength)

        var j = 0
        var i = 0
        while (i < curLen * 2) {
            fftData[i] = samples[j]
            fftData[i + 1] = 0.0f
            j++
            i += 2
        }
        if (!performFft(fftData, maxLength)) return false

        samples.fill(0f, 0, length)

        val maxHalfLength = (maxLength / 2) + 1
        if (maxHalfLength == 0) return false

        var n = 0
        for (k in 0 until maxHalfLength) {
            samples[k] = ((fftData[n + 1] * fftData[n + 1] + fftData[n] * fftData[n]) * 2f) / (maxLength.toFloat() * 0.5f)
            n += 2
        }
        samples[0] = (fftData[1] * fftData[1] + fftData[0] * fftData[0]) / (maxLength.toFloat() * 0.5f)
        val li = (maxHalfLength - 1) * 2
        samples[maxHalfLength - 1] = (fftData[li + 1] * fftData[li + 1] + fftData[li] * fftData[li]) / (maxLength.toFloat() * 0.5f)
        return true
    }

    /**
     * Scales the power at each frequency and sums it into [bands]; false where the fast band,
     * the whole, or all but the very slow band has none. The peak is the strongest of the fast
     * band, and is 0 until that band begins.
     */
    private fun sumBands(samples: FloatArray, length: Int, bands: Bands): Boolean {
        for (n in 0 until 65) {
            val currentFrequency = FREQ_STEP * n.toFloat()
            samples[n] = (((samples[n].toDouble() * 64.0) / length.toFloat().toDouble()) * 0.5).toFloat()
            bands.totalPsd += FREQ_STEP * samples[n]

            if (bands.vlfCount >= bands.vlfSamples.size || bands.hfCount >= bands.hfSamples.size) return false

            if (currentFrequency <= 0.4f) {
                bands.lfHfVlfTotalPsd += FREQ_STEP * samples[n]

                if (currentFrequency >= 0.0f && currentFrequency < 0.04f) {
                    bands.vlfPsd += FREQ_STEP * samples[n]
                    bands.vlfSamples[bands.vlfCount] = samples[n]
                    bands.vlfCount++
                } else if (currentFrequency >= 0.04f && currentFrequency < 0.15f) {
                    bands.lfPsd += FREQ_STEP * samples[n]
                } else if (currentFrequency >= 0.15f && currentFrequency <= 0.4f) {
                    bands.hfPsd += FREQ_STEP * samples[n]
                    bands.hfSamples[bands.hfCount] = samples[n]
                    bands.hfCount++
                }

                if (currentFrequency >= 0.15f) {
                    if (bands.peakPower < samples[n]) {
                        bands.peakPower = samples[n]
                        bands.peakFrequency = currentFrequency
                    }
                } else {
                    bands.peakPower = 0f
                    bands.peakFrequency = 0f
                }
            }
        }

        return !(
            bands.hfPsd.toDouble() == 0.0 || bands.totalPsd.toDouble() == 0.0 ||
                bands.lfHfVlfTotalPsd == bands.vlfPsd || bands.lfHfVlfTotalPsd.toDouble() == 0.0
            )
    }

    /**
     * Writes into [outputIndices] each inner point of [data] that is not where a fall, or a
     * level stretch, turns upward or levels out: the peaks, and every point on a steady run.
     * The count written.
     */
    private fun processDataTrends(data: FloatArray, dataSize: Int, outputIndices: IntArray, maxOutputSize: Int): Int {
        val trendCount = dataSize - 1
        val trends = IntArray(trendCount)
        for (i in 0 until trendCount) {
            trends[i] = java.lang.Float.compare(data[i], data[i + 1])
        }

        var processedIndicesCount = 0
        var i = 0
        while (i < (dataSize - 2) && processedIndicesCount < maxOutputSize) {
            val currentTrend = trends[i]
            val nextTrend = trends[i + 1]
            if (nextTrend > currentTrend) {
                trends[i] = 2
            } else if (nextTrend != currentTrend) {
                trends[i] = 0
            } else {
                trends[i] = 1
            }
            if (trends[i] != 0) {
                outputIndices[processedIndicesCount++] = i + 1
            }
            i++
        }
        return processedIndicesCount
    }

    /**
     * The index of the strongest of the first [length] of [samples] that [processDataTrends]
     * keeps, or of the strongest of them all where it keeps none or there are under three;
     * -1 where there are none.
     */
    private fun dominantPeak(samples: FloatArray, length: Int): Int {
        if (length == 0) return -1

        var maxValue = 0.0f
        var maxValueIndex = 0
        for (i in 0 until length) {
            if (samples[i] > maxValue) {
                maxValue = samples[i]
                maxValueIndex = i
            }
        }
        if (length < 3) return maxValueIndex

        val processedIndices = IntArray(40)
        val validIndicesCount = processDataTrends(samples, length, processedIndices, processedIndices.size)
        if (validIndicesCount < 0) return -1
        if (validIndicesCount == 0) return maxValueIndex

        var peakValue = 0.0f
        var peakIndex = 0
        for (i in 0 until validIndicesCount) {
            val index = processedIndices[i]
            if (index >= length) return -1
            if (samples[index] > peakValue) {
                peakIndex = index
                peakValue = samples[index]
            }
        }
        return peakIndex
    }

    /** The points the beats are read off into: 128 for the transform and two to spare. */
    private const val SAMPLES = 130

    /** The step between two frequencies of the spectrum, in hertz: a sixty-fourth. */
    private const val FREQ_STEP = 0.015625f
}

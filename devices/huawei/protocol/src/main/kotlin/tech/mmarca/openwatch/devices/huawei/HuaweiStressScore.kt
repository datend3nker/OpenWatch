package tech.mmarca.openwatch.devices.huawei

import kotlin.math.max
import kotlin.math.min

/**
 * The stress score of [HuaweiStressHrv]'s ten figures: each figure is set against the mean and
 * the deviation the band's model was fitted with, the ten are weighed into a factor from 0 to
 * 7, and the factor is spread over the scores 15 to 90. In single
 * precision, as the reference arithmetic is; the numbers are the band's.
 */
public object HuaweiStressScore {

    /** The factor, 0 to 7, of the ten [features], which the band is sent beside the score. */
    public fun factor(features: FloatArray): Float {
        val scaled = features.clone()
        for (i in MEANS.indices) {
            scaled[i] = (scaled[i] - MEANS[i]) / DEVIATIONS[i]
        }
        var score = SCORE_INIT_VALUE
        for (i in COEFFICIENTS.indices) {
            score += scaled[i] * COEFFICIENTS[i]
        }
        return max(MIN_SCORE, min(score, MAX_SCORE))
    }

    /** The score, 15 to 90, of a [factor]. */
    public fun score(factor: Float): Int {
        val clampedValue = max(MIN_SCORE, min(factor, MAX_SCORE))
        val normalized = min(max(((clampedValue * 14.0f) + 1.5f).toInt(), 1), 99)
        return min(max(normalized, OUTPUT_MIN), OUTPUT_MAX)
    }

    /** The level of a [score], 1 relaxed to 4 high: 1 to a score of 29, 2 to 59, 3 to 79, 4 above. */
    public fun level(score: Int): Int = when {
        score <= 29 -> 1
        score <= 59 -> 2
        score <= 79 -> 3
        else -> 4
    }

    /** The mean of each figure, in [HuaweiStressHrv.features]' order. */
    private val MEANS = floatArrayOf(
        19.381044f, 5.5441837f, 184.17795f, 33.487267f, 32.97501f,
        677.911f, 0.43178082f, 147.99915f, 208.32425f, 37.63596f,
    )

    /** The standard deviation of each figure. */
    private val DEVIATIONS = floatArrayOf(
        9.474176f, 1.9308523f, 54.48858f, 25.893078f, 16.267557f,
        130.61485f, 0.1747625f, 170.24158f, 245.64342f, 19.478745f,
    )

    /** The weight of each figure; four of them count for nothing. */
    private val COEFFICIENTS = floatArrayOf(
        0.16605523f, 0.24399279f, 0.0f, 0.0f, -0.07095941f,
        -0.20609115f, 0.0f, -0.14579488f, -0.09786916f, 0.0f,
    )

    private const val SCORE_INIT_VALUE = 3.835272f
    private const val MIN_SCORE = 0.0f
    private const val MAX_SCORE = 7.0f
    private const val OUTPUT_MIN = 15
    private const val OUTPUT_MAX = 90
}

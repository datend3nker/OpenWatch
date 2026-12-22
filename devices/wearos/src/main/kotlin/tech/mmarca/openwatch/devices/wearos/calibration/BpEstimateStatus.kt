package tech.mmarca.openwatch.devices.wearos.calibration

import java.time.ZoneId
import java.time.ZoneOffset
import tech.mmarca.healthcalculations.signal.CuffEstimateResult
import tech.mmarca.healthcalculations.signal.CuffEstimateSample
import tech.mmarca.healthcalculations.signal.CuffEstimateStatus
import tech.mmarca.healthcalculations.signal.CuffEstimateValidation

/**
 * Whether the pairs kept are enough, and good enough, for an estimate to be worth showing: the counts and the verdict of
 * [CuffEstimateValidation], never a pressure, a model or an error range.
 */
data class BpEstimateStatus(
    val status: CuffEstimateStatus,
    val pairs: Int,
    val validPairs: Int,
    val requiredPairs: Int,
    /** Pairs whose window had a confidence below the good one: kept and shown, never counted in [validPairs]. */
    val lowConfidencePairs: Int = 0,
) {
    companion object {
        val NONE = BpEstimateStatus(CuffEstimateStatus.NOT_ENOUGH_PAIRS, 0, 0, CuffEstimateValidation.MIN_PAIRS)

        internal fun of(result: CuffEstimateResult, lowConfidencePairs: Int = 0) =
            BpEstimateStatus(result.status, result.inputPairs, result.validPairs, result.requiredPairs, lowConfidencePairs)

        /**
         * Whether the validation takes this pair as a sample ([CuffEstimateValidation.usable]: the gap, the usable beats,
         * the window's confidence and its motion), so what a screen shows as paired is what the validation counts. The
         * hour of the day is no part of it, so the zone is not asked.
         */
        fun isUsableSample(pair: BpCalibrationPair): Boolean =
            CuffEstimateValidation.usable(samples(listOf(pair), ZoneOffset.UTC).first())

        /** The validation's input for the pairs kept: the window's features in milliseconds and ratios, the cuff's values. */
        internal fun samples(pairs: List<BpCalibrationPair>, zone: ZoneId): List<CuffEstimateSample> = pairs.map { p ->
            val w = p.features
            CuffEstimateSample(
                cuffAtMillis = p.pair.cuff.atMillis,
                gapMillis = p.pair.distanceMillis,
                usableBeats = w.beats,
                signalQuality = w.quality100 / PERCENT,
                motionLevel = w.motion1000?.let { it / MILLI },
                intervalMillis = w.intervalMillis.toDouble(),
                riseMillis = w.rise10 / TENTHS,
                widthHalfMillis = w.widthHalf10?.let { it / TENTHS },
                bOverA = w.bOverA1000?.let { it / MILLI },
                augmentationProxy = w.augmentation1000?.let { it / MILLI },
                hourOfDay = BpCalibrationPairs.hourOf(p.pair.cuff.atMillis, zone),
                pulseBpm = p.pair.cuff.pulseBpm,
                systolicMmHg = p.pair.cuff.systolicMmHg,
                diastolicMmHg = p.pair.cuff.diastolicMmHg,
            )
        }

        private const val PERCENT = 100.0
        private const val MILLI = 1000.0
        private const val TENTHS = 10.0
    }
}

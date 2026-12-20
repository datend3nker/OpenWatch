package tech.mmarca.openwatch.devices.core.naps

import java.time.Instant
import tech.mmarca.healthcalculations.insights.EstimatedSleepSession
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.EstimatedStageSpan
import tech.mmarca.healthcalculations.insights.WearNap
import tech.mmarca.healthcalculations.insights.WearNaps.NapAnswer
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason

/** Synthetic nap evidence: nothing here is a person's. */
internal val T0: Instant = Instant.parse("2030-01-10T12:00:00Z")

internal fun at(minutes: Long): Instant = T0.plusSeconds(minutes * 60)

internal fun reason(
    fromMin: Long,
    toMin: Long,
    deepShare: Float = 0.6f,
    sleepVoteShare: Float = 0.9f,
    wake: List<Float> = listOf(0.1f, 0.2f, 0.3f),
    yes: List<NapAnswer> = emptyList(),
): NapReason {
    val session = EstimatedSleepSession(
        onset = at(fromMin), end = at(toMin), inProgress = false,
        stages = listOf(EstimatedStageSpan(at(fromMin), at(toMin), EstimatedStage.LIGHT)),
        sleepMinutes = (toMin - fromMin).toInt(), awakeMinutes = 0, unknownMinutes = 0, deepThreshold = 0.6f, remThreshold = 0.6f,
    )
    return NapReason(
        nap = WearNap(session), wakingLevel = 70f, requiredDrop = 8f, daytime = true, medianHeartRate = 58f,
        sleepShare = 0.95f, meanMovement = 1.5f, onsetLookbackMinutes = 3, deepShare = deepShare, wakeProbability = wake,
        sleepVoteShare = sleepVoteShare, meanPulseDrop = 9f, meanAngleChange = 2.5f, yesIntervals = yes,
    )
}

internal fun fresh(fromMin: Long, toMin: Long, deepShare: Float = 0.6f) = FreshNap(reason(fromMin, toMin, deepShare), 3600)

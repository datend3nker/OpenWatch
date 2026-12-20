package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import tech.mmarca.healthcalculations.insights.EstimatedSleepSession
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.EstimatedStageSpan
import tech.mmarca.healthcalculations.insights.WearNap
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.openwatch.devices.core.naps.FreshNap

/** Synthetic nap candidates for the phone side's tests. */
internal object WearOsNapTestData {
    fun fresh(from: Instant, minutes: Long): FreshNap {
        val to = from.plusSeconds(minutes * 60)
        val session = EstimatedSleepSession(
            from, to, false, listOf(EstimatedStageSpan(from, to, EstimatedStage.LIGHT)), minutes.toInt(), 0, 0, 0.6f, 0.6f,
        )
        return FreshNap(NapReason(WearNap(session), 70f, 8f, true, 58f, 0.9f, 1.5f, 3, 0.6f, listOf(0.1f, 0.2f, 0.3f), 0.9f, 9f, 2f), 0)
    }
}

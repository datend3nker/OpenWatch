package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.EstimatedSleepSession
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.EstimatedStageSpan
import tech.mmarca.healthcalculations.insights.WearNap
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.healthcalculations.model.WearMinuteFlags

class WearOsNapAutoConfirmTest {
    private val t0 = Instant.parse("2030-03-01T12:00:00Z")

    private fun reason(minutes: Long, deep: Float, vote: Float, p75: Float = 0.2f): NapReason {
        val end = t0.plusSeconds(minutes * 60)
        val session = EstimatedSleepSession(
            onset = t0, end = end, inProgress = false, stages = listOf(EstimatedStageSpan(t0, end, EstimatedStage.LIGHT)),
            sleepMinutes = minutes.toInt(), awakeMinutes = 0, unknownMinutes = 0, deepThreshold = 0.6f, remThreshold = 0.6f,
        )
        return NapReason(
            nap = WearNap(session), wakingLevel = 70f, requiredDrop = 8f, daytime = true, medianHeartRate = 58f, sleepShare = 1f,
            meanMovement = 1f, onsetLookbackMinutes = 2, deepShare = deep, wakeProbability = listOf(0.05f, 0.1f, p75),
            sleepVoteShare = vote, meanPulseDrop = 10f, meanAngleChange = 2f,
        )
    }

    private fun minutes(screenAt: Long? = null) = (0 until 120L).map {
        WearSleepMinutes.minute(t0.plusSeconds(it * 60), 0f, 55f, ZoneOffset.UTC, flags = WearMinuteFlags.HR_RECORDING or if (it == screenAt) WearMinuteFlags.SCREEN_ON else 0)
    }

    private fun ok(
        r: NapReason,
        minutes: List<tech.mmarca.healthcalculations.model.WearSleepMinute> = minutes(),
        steps: List<WearOsStepMinute> = emptyList(),
        workouts: List<ClosedRange<Instant>> = emptyList(),
    ) = WearOsNapAutoConfirm.isUnambiguous(r, minutes, steps, workouts)

    @Test fun `a long deep still nap with every vote passes (the bus-like shape)`() = assertTrue(ok(reason(90, 1f, 1f, 0.1f)))

    @Test fun `a desk-like nap of 21 or 41 minutes with half deep share fails`() {
        assertFalse(ok(reason(21, 0.5f, 0.9f)))
        assertFalse(ok(reason(41, 0.5f, 0.9f)))
    }

    @Test fun `each criterion alone refuses`() {
        assertFalse(ok(reason(44, 1f, 1f)))
        assertTrue(ok(reason(45, 0.95f, 0.95f, 0.35f)))
        assertFalse(ok(reason(60, 0.94f, 1f)))
        assertFalse(ok(reason(60, 1f, 0.94f)))
        assertFalse(ok(reason(60, 1f, 1f, 0.36f)))
    }

    @Test fun `a screen-on minute, a step or a workout inside refuses`() {
        val r = reason(60, 1f, 1f)
        assertFalse(ok(r, minutes(screenAt = 30)))
        assertTrue(ok(r, minutes(screenAt = 100)))
        assertFalse(ok(r, steps = listOf(WearOsStepMinute(t0.plusSeconds(20 * 60), 3))))
        assertTrue(ok(r, steps = listOf(WearOsStepMinute(t0.plusSeconds(20 * 60), 0))))
        assertTrue(ok(r, steps = listOf(WearOsStepMinute(t0.plusSeconds(90 * 60), 9))))
        assertFalse(ok(r, workouts = listOf(t0.plusSeconds(50 * 60)..t0.plusSeconds(70 * 60))))
        assertTrue(ok(r, workouts = listOf(t0.minusSeconds(3600)..t0.minusSeconds(60))))
    }

    @Test fun `missing quartiles refuse`() {
        assertFalse(ok(reason(60, 1f, 1f).copy(wakeProbability = emptyList())))
    }
}

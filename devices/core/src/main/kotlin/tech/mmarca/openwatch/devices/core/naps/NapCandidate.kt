package tech.mmarca.openwatch.devices.core.naps

import java.time.Instant
import tech.mmarca.healthcalculations.insights.EstimatedSleepSession
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.EstimatedStageSpan
import tech.mmarca.healthcalculations.insights.WearNap
import tech.mmarca.healthcalculations.insights.WearNaps.NapAnswer
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason

/**
 * A nap the estimate found and the wearer has not (yet) confirmed, with the evidence it was found on.
 * Nothing about it is written to Health Connect or shown as sleep until [confirmed]: that is, until the
 * wearer answered yes ([NapCandidateStore.answer]) or it was unambiguous enough to skip the question
 * ([auto], [NapAutoConfirm]). [id] is the store's own counter, stable over a re-estimate; [offsetSeconds]
 * is the zone offset the onset had.
 */
data class NapCandidate(
    val id: Int,
    val reason: NapReason,
    val offsetSeconds: Int,
    val auto: Boolean = false,
) {
    val from: Instant get() = reason.nap.onset
    val to: Instant get() = reason.nap.end
    val confirmed: Boolean get() = reason.confirmed
    val durationMinutes: Int get() = ((to.epochSecond - from.epochSecond) / SECONDS_PER_MINUTE).toInt()
}

/** What became of a candidate, for [NapCandidateObserver]. */
enum class NapState(val token: String) {
    UNANSWERED("unanswered"),
    YES("yes"),
    NO("no"),
    AUTO("auto"),
    EXPIRED("expired"),
}

/** Told of each candidate's first sight and of each way it ended or was confirmed. */
fun interface NapCandidateObserver {
    fun onState(candidate: NapCandidate, state: NapState)
}

internal const val SECONDS_PER_MINUTE = 60L

/** The stored text of a candidate, answers and the like: one line each, fields by `|`. Unreadable lines are dropped. */
internal object NapCandidateCodec {
    private const val NONE = "-"

    fun format(candidate: NapCandidate): String {
        val r = candidate.reason
        val s = r.nap.session
        return listOf(
            candidate.id, candidate.offsetSeconds, if (candidate.auto) 1 else 0,
            s.onset.epochSecond, s.end.epochSecond, if (s.inProgress) 1 else 0,
            s.sleepMinutes, s.awakeMinutes, s.unknownMinutes, s.deepThreshold, s.remThreshold,
            s.stages.joinToString(";") { "${it.start.epochSecond}:${it.end.epochSecond}:${stageChar(it.stage)}" }.ifEmpty { NONE },
            r.wakingLevel, r.requiredDrop, if (r.daytime) 1 else 0, r.medianHeartRate ?: NONE,
            r.sleepShare, r.meanMovement, r.onsetLookbackMinutes, r.deepShare,
            r.wakeProbability.joinToString(","), r.sleepVoteShare, r.meanPulseDrop, r.meanAngleChange ?: NONE,
            r.yesIntervals.joinToString(";") { "${it.from.epochSecond}:${it.to.epochSecond}" }.ifEmpty { NONE },
        ).joinToString("|")
    }

    fun parse(line: String): NapCandidate? = try {
        val f = line.split('|')
        if (f.size != FIELDS) null else read(f)
    } catch (_: RuntimeException) {
        null
    }

    private fun read(f: List<String>): NapCandidate? {
        val stages = if (f[11] == NONE) emptyList() else f[11].split(';').map { span ->
            val p = span.split(':')
            EstimatedStageSpan(Instant.ofEpochSecond(p[0].toLong()), Instant.ofEpochSecond(p[1].toLong()), stageOf(p[2]) ?: return null)
        }
        val session = EstimatedSleepSession(
            onset = Instant.ofEpochSecond(f[3].toLong()), end = Instant.ofEpochSecond(f[4].toLong()), inProgress = f[5] == "1",
            stages = stages, sleepMinutes = f[6].toInt(), awakeMinutes = f[7].toInt(), unknownMinutes = f[8].toInt(),
            deepThreshold = f[9].toFloat(), remThreshold = f[10].toFloat(),
        )
        if (!session.end.isAfter(session.onset)) return null
        val yes = if (f[24] == NONE) emptyList() else f[24].split(';').map { p ->
            val t = p.split(':')
            NapAnswer(Instant.ofEpochSecond(t[0].toLong()), Instant.ofEpochSecond(t[1].toLong()), slept = true)
        }
        val reason = NapReason(
            nap = WearNap(session), wakingLevel = f[12].toFloat(), requiredDrop = f[13].toFloat(), daytime = f[14] == "1",
            medianHeartRate = f[15].toFloatOrNullUnless(), sleepShare = f[16].toFloat(), meanMovement = f[17].toFloat(),
            onsetLookbackMinutes = f[18].toInt(), deepShare = f[19].toFloat(),
            wakeProbability = f[20].split(',').map { it.toFloat() }, sleepVoteShare = f[21].toFloat(),
            meanPulseDrop = f[22].toFloat(), meanAngleChange = f[23].toFloatOrNullUnless(), yesIntervals = yes,
        )
        return NapCandidate(f[0].toInt(), reason, f[1].toInt(), f[2] == "1")
    }

    fun formatAnswer(a: NapAnswer): String = "${a.from.epochSecond}|${a.to.epochSecond}|${if (a.slept) 1 else 0}"

    fun parseAnswer(line: String): NapAnswer? = try {
        val f = line.split('|')
        if (f.size != 3) null else NapAnswer(Instant.ofEpochSecond(f[0].toLong()), Instant.ofEpochSecond(f[1].toLong()), f[2] == "1")
    } catch (_: RuntimeException) {
        null
    }

    private fun String.toFloatOrNullUnless(): Float? = if (this == NONE) null else toFloat()

    private fun stageChar(stage: EstimatedStage): Char = when (stage) {
        EstimatedStage.AWAKE -> 'a'
        EstimatedStage.LIGHT -> 'l'
        EstimatedStage.DEEP -> 'd'
        EstimatedStage.REM -> 'r'
        EstimatedStage.UNKNOWN -> 'u'
    }

    private fun stageOf(c: String): EstimatedStage? = when (c) {
        "a" -> EstimatedStage.AWAKE
        "l" -> EstimatedStage.LIGHT
        "d" -> EstimatedStage.DEEP
        "r" -> EstimatedStage.REM
        "u" -> EstimatedStage.UNKNOWN
        else -> null
    }

    private const val FIELDS = 25
}

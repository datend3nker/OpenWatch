package tech.mmarca.openwatch.devices.wearos

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.WearOsSyncPreferences
import tech.mmarca.openwatch.devices.core.naps.NapCandidate
import tech.mmarca.openwatch.devices.core.naps.NapCandidateObserver
import tech.mmarca.openwatch.devices.core.naps.NapState

/**
 * The debug record of the nap candidates, while the phone's `recordNapCandidates` setting is on: one CSV line in
 * `files/nap-candidates.csv` each time a candidate is first seen and each time it is answered or expires. A line
 * holds the hour the nap began and ended (the hour of day, no date), its length, the evidence the estimate found it
 * on, and the state (`unanswered`, `yes`, `no`, `auto`, `expired`); never a date, a place, a name or free text. The
 * file stays on the phone (nothing sends it) and is bounded: past [MAX_LINES] the oldest lines go. A debug build
 * only: take it with `adb exec-out run-as <package> cat files/nap-candidates.csv`.
 */
@Singleton
class NapCandidateLog(private val file: File, private val enabled: () -> Boolean) : NapCandidateObserver {

    @Inject
    constructor(@ApplicationContext context: Context, preferences: WearOsSyncPreferences) :
        this(File(context.filesDir, FILE_NAME), { preferences.recordNapCandidates })

    @Synchronized
    override fun onState(candidate: NapCandidate, state: NapState) {
        if (!enabled()) return
        try {
            val fresh = !file.exists() || file.length() == 0L
            if (fresh) file.writeText(HEADER + "\n")
            file.appendText(line(candidate, state) + "\n")
            trim()
        } catch (error: java.io.IOException) {
            WearOsLog.log("nap candidates: could not write the log: ${error::class.java.simpleName}")
        }
    }

    internal fun line(c: NapCandidate, state: NapState): String {
        val r = c.reason
        val offset = ZoneOffset.ofTotalSeconds(c.offsetSeconds)
        val wake = r.wakeProbability
        return listOf(
            c.id, hourOf(c.from, offset), hourOf(c.to, offset), c.durationMinutes, state.token,
            fmt(r.deepShare), fmt(r.sleepVoteShare), fmt(r.sleepShare),
            wake.getOrNull(0)?.let(::fmt).orEmpty(), wake.getOrNull(1)?.let(::fmt).orEmpty(), wake.getOrNull(2)?.let(::fmt).orEmpty(),
            fmt(r.meanPulseDrop), fmt(r.requiredDrop), r.meanAngleChange?.let(::fmt).orEmpty(),
            fmt(r.meanMovement), r.onsetLookbackMinutes, if (r.daytime) 1 else 0, r.yesIntervals.size,
        ).joinToString(",")
    }

    private fun trim() {
        if (file.length() < TRIM_CHECK_BYTES) return
        val lines = file.readLines()
        if (lines.size <= MAX_LINES) return
        file.writeText((listOf(HEADER) + lines.drop(1).takeLast(MAX_LINES * KEEP_NUM / KEEP_DEN)).joinToString("\n") + "\n")
    }

    private fun hourOf(at: Instant, offset: ZoneOffset): Int = at.atOffset(offset).hour

    private fun fmt(v: Float): String = String.format(java.util.Locale.ROOT, "%.2f", v)

    companion object {
        const val FILE_NAME = "nap-candidates.csv"
        const val MAX_LINES = 2000
        private const val KEEP_NUM = 3
        private const val KEEP_DEN = 4
        private const val TRIM_CHECK_BYTES = 8_000L
        const val HEADER =
            "id,onset_hour,end_hour,minutes,state,deep_share,sleep_vote_share,sleep_share,wake_p25,wake_p50,wake_p75," +
                "pulse_drop,required_drop,angle_change,movement,onset_lookback,daytime,yes_intervals"
    }
}

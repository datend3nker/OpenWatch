package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.Record
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.healthcalculations.model.WearSleepMinute
import tech.mmarca.openwatch.devices.core.naps.FreshNap
import tech.mmarca.openwatch.devices.core.naps.NapCandidateStore

/**
 * The naps of one sleep pull. The estimate only finds candidates; they go into the [NapCandidateStore], which applies
 * the wearer's answers, and only the nap candidates the wearer confirmed (or the skip did, [WearOsNapAutoConfirm]) are
 * written as sleep sessions, one under the id of its onset. An unconfirmed candidate is written nowhere, and a session an
 * earlier run wrote for one (an older version wrote every nap) is removed. A session the wearer later answered no to,
 * or whose span changed so that it is no longer confirmed whole, is removed too. A session from anywhere else that
 * overlaps a nap wins when the switch for writing beside others is off.
 */
internal class WearOsNapSync(
    private val store: NapCandidateStore,
    private val estimates: WearOsSleepEstimateRemoval,
    private val autoConfirm: () -> Boolean,
    private val writeSleepBesideOthers: () -> Boolean,
    private val hasForeignRecord: suspend (Instant, Instant) -> Boolean,
    private val write: suspend (Record) -> Unit,
    private val workoutRanges: suspend (Instant, Instant) -> List<ClosedRange<Instant>>?,
    private val clock: () -> Instant,
    /** The candidates of the minutes (the estimate); a test hands its own. */
    private val candidatesOf: (List<WearSleepMinute>, Instant) -> List<FreshNap> = WearOsSleepImport::napCandidates,
    /** The write gate as it is now, null when other apps' sessions cannot be read (nothing is written then). */
    private val sessionsNow: suspend () -> WearOsSleepSessionWrites? = { null },
) {

    /**
     * Updates the store from [minutes] of [deviceId] and writes its confirmed naps unless [writeSessions] is false. Returns how many
     * were written. [stepsOver] reads the watch's steps over a span (null when it cannot): a candidate the skip of the question
     * would take is checked against the steps of its whole span, never against what this sync happened to pull.
     */
    suspend fun run(
        deviceId: String,
        minutes: List<WearSleepMinute>,
        cursor: Instant,
        salt: String,
        sessions: WearOsSleepSessionWrites,
        stepsOver: suspend (Instant, Instant) -> List<WearOsStepMinute>?,
        writeSessions: Boolean,
    ): Int {
        val now = clock()
        val fresh = candidatesOf(minutes, cursor)
        val decided = decideAuto(fresh.map { it.reason }, minutes, stepsOver)
        store.update(deviceId, fresh, now) { reason -> decided.any { it === reason || sameSpan(it, reason) } }
        WearOsLog.log("nap: ${fresh.size} candidate(s), ${store.confirmed(deviceId).size} confirmed, ${store.open(now, deviceId).size} open")
        if (!writeSessions) return 0
        return writeConfirmed(deviceId, salt, sessions, now)
    }

    /** The candidates the skip may take: each passes every count, with the steps and workouts of its own span read for it. */
    private suspend fun decideAuto(
        candidates: List<NapReason>,
        minutes: List<WearSleepMinute>,
        stepsOver: suspend (Instant, Instant) -> List<WearOsStepMinute>?,
    ): List<NapReason> {
        if (!autoConfirm()) return emptyList()
        val worth = candidates.filter { WearOsNapAutoConfirm.isUnambiguous(it, minutes, emptyList(), emptyList()) }
        if (worth.isEmpty()) return emptyList()
        val taken = ArrayList<NapReason>()
        for (reason in worth) {
            val from = reason.nap.onset
            val to = reason.nap.end
            // A minute of steps begins up to a minute before the nap; unreadable steps or workouts mean the wearer is asked.
            val steps = try {
                stepsOver(from.minusSeconds(MINUTE), to)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                WearOsLog.log("nap: could not read the steps, the question is asked: ${error::class.java.simpleName}")
                null
            } ?: continue
            val workouts = workoutRangesOf(from, to) ?: continue
            if (WearOsNapAutoConfirm.isUnambiguous(reason, minutes, steps, workouts)) taken += reason
        }
        return taken
    }

    private fun sameSpan(a: NapReason, b: NapReason) = a.nap.onset == b.nap.onset && a.nap.end == b.nap.end

    /** An answer arrived with this sync's entries, after the sleep pull: the naps it confirmed are written now, those it refused removed. */
    suspend fun writeAfterAnswers(deviceId: String, salt: String) {
        val sessions = sessionsNow() ?: return
        writeConfirmed(deviceId, salt, sessions)
    }

    /**
     * Writes what [deviceId]'s confirmed naps are and removes what is not (any more). A session that could not be removed stays
     * recorded as written, so the next run tries again; one that was forgotten with its candidate's age is left in Health Connect.
     */
    suspend fun writeConfirmed(deviceId: String, salt: String, sessions: WearOsSleepSessionWrites, now: Instant = clock()): Int {
        var written = 0
        val onsets = HashSet<Long>()
        for (nap in store.confirmed(deviceId)) {
            if (!sessions.allowed) break
            val record = WearOsSleepImport.napRecord(nap.reason.nap, ZoneOffset.ofTotalSeconds(nap.offsetSeconds), version = now.toEpochMilli(), salt = salt) ?: continue
            if (!writeSleepBesideOthers() && hasForeignRecord(nap.from, nap.to)) {
                WearOsLog.log("nap: Health Connect already holds a session from elsewhere, skipping")
                sessions.write("nap") { estimates.otherNaps(nap.from, nap.to, keepId = null, salt) }
                continue
            }
            val wrote = sessions.write("nap") {
                estimates.otherNaps(nap.from, nap.to, keepId = WearOsSleepImport.napClientRecordId(nap.reason.nap, salt), salt)
                write(record)
            }
            if (wrote) {
                written++
                onsets += nap.from.toEpochMilli()
            }
        }
        if (!sessions.allowed) return written
        val kept = HashSet(onsets)
        val stale = store.writtenOnsets(deviceId) - onsets
        if (stale.isNotEmpty()) {
            var gone = false
            sessions.write("nap") { gone = estimates.byIds(stale.map { WearOsSleepImport.napClientRecordId(it, salt) }) }
            if (!gone) kept += stale
        }
        // An unconfirmed candidate has no session: one an earlier version wrote for it goes (tried again while it is open).
        for (open in store.open(now, deviceId)) {
            sessions.write("nap") { estimates.otherNaps(open.from, open.to, keepId = null, salt) }
        }
        store.setWritten(deviceId, kept, now)
        return written
    }

    private suspend fun workoutRangesOf(from: Instant, to: Instant): List<ClosedRange<Instant>>? = try {
        workoutRanges(from, to)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        WearOsLog.log("nap: could not read workouts, no nap is taken without the question: ${error::class.java.simpleName}")
        null
    }

    private companion object {
        const val MINUTE = 60L
    }
}

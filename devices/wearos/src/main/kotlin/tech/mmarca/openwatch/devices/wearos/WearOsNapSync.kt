package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.Record
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import tech.mmarca.healthcalculations.model.WearSleepMinute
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
    /** The write gate as it is now, null when other apps' sessions cannot be read (nothing is written then). */
    private val sessionsNow: suspend () -> WearOsSleepSessionWrites?,
) {

    /** Updates the store from [minutes] and writes the confirmed naps unless [writeSessions] is false. Returns how many were written. */
    suspend fun run(
        minutes: List<WearSleepMinute>,
        cursor: Instant,
        salt: String,
        sessions: WearOsSleepSessionWrites,
        steps: List<WearOsStepMinute>?,
        writeSessions: Boolean,
    ): Int {
        val now = clock()
        val fresh = WearOsSleepImport.napCandidates(minutes, cursor)
        val workouts = if (autoConfirm() && steps != null && fresh.isNotEmpty()) workoutRangesOf(fresh.minOf { it.reason.nap.onset }, fresh.maxOf { it.reason.nap.end }) else null
        store.update(fresh, now) { reason ->
            workouts != null && steps != null && WearOsNapAutoConfirm.isUnambiguous(reason, minutes, steps, workouts)
        }
        WearOsLog.log("nap: ${fresh.size} candidate(s), ${store.confirmed().size} confirmed, ${store.candidates.value.count { !it.confirmed }} open")
        if (!writeSessions) return 0
        return writeConfirmed(salt, sessions, now)
    }

    /** An answer arrived with this sync's entries, after the sleep pull: the naps it confirmed are written now, those it refused removed. */
    suspend fun writeAfterAnswers(salt: String) {
        val sessions = sessionsNow() ?: return
        writeConfirmed(salt, sessions)
    }

    /** Writes what is confirmed now and removes what is not (any more); also the sessions after an answer that came between syncs. */
    suspend fun writeConfirmed(salt: String, sessions: WearOsSleepSessionWrites, now: Instant = clock()): Int {
        var written = 0
        val onsets = HashSet<Long>()
        for (nap in store.confirmed()) {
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
        val stale = store.writtenOnsets() - onsets
        if (stale.isNotEmpty()) {
            sessions.write("nap") { estimates.byIds(stale.map { WearOsSleepImport.napClientRecordId(it, salt) }) }
        }
        // An unconfirmed candidate has no session: one an earlier version wrote for it goes.
        for (open in store.candidates.value.filter { !it.confirmed }) {
            sessions.write("nap") { estimates.otherNaps(open.from, open.to, keepId = null, salt) }
        }
        store.setWritten(onsets, now)
        return written
    }

    private suspend fun workoutRangesOf(from: Instant, to: Instant): List<ClosedRange<Instant>>? = try {
        workoutRanges(from.minus(LOOKAROUND), to.plus(LOOKAROUND))
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        WearOsLog.log("nap: could not read workouts, no nap is taken without the question: ${error::class.java.simpleName}")
        null
    }

    private companion object {
        val LOOKAROUND: java.time.Duration = java.time.Duration.ofHours(12)
    }
}

package tech.mmarca.openwatch.devices.wearos.calibration

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DebugBuild

/**
 * The debug export of the pairs, `files/bp-pairs.csv`: a line a pair with the window's features and the cuff's
 * systolic and diastolic (and its pulse), the hour of the day of the cuff reading and no date, for the later offline check of the
 * features against the cuff. Written, whole, by a debuggable build only; it stays on the phone (take it with
 * `adb exec-out run-as <package> cat files/bp-pairs.csv`). A release build writes nothing, and removes a file that is there.
 */
@Singleton
class BpPairsCsv(private val file: File, private val debug: () -> Boolean, private val zone: () -> ZoneId) {

    @Inject
    constructor(@ApplicationContext context: Context, build: DebugBuild) :
        this(File(context.filesDir, FILE_NAME), build::isDebug, ZoneId::systemDefault)

    @Synchronized
    fun write(pairs: List<BpCalibrationPair>) {
        try {
            if (!debug()) {
                if (file.exists()) file.delete()
                return
            }
            file.writeText((listOf(HEADER) + pairs.map(::line)).joinToString("\n", postfix = "\n"))
        } catch (_: IOException) {
            // A debug aid: a full disk loses a file, nothing else.
        }
    }

    internal fun line(p: BpCalibrationPair): String {
        val w = p.features
        val c = p.pair.cuff
        return listOf(
            BpCalibrationPairs.hourOf(c.atMillis, zone()),
            if (w.onDemand) 1 else 0,
            p.pair.distanceMillis / MILLIS_PER_MINUTE,
            w.beats, w.detectedBeats, w.quality100, w.intervalMillis, w.rise10,
            w.widthHalf10 ?: "", w.bOverA1000 ?: "", w.augmentation1000 ?: "", w.motion1000 ?: "",
            c.systolicMmHg, c.diastolicMmHg, c.pulseBpm,
        ).joinToString(",")
    }

    companion object {
        const val FILE_NAME = "bp-pairs.csv"
        const val HEADER = "hour,on_demand,gap_min,beats,detected,quality100,interval_ms,rise10,width_half10,b_over_a1000,aug1000,motion1000,sys,dia,pulse"
        private const val MILLIS_PER_MINUTE = 60_000L
    }
}

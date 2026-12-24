package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/** What OpenBridge gave for a watch's satellite data. */
sealed interface HuaweiBridgeAgnss {
    /** The `HW_AGNSS_RTCM_33` file, made at [madeAtMillis]. */
    class Ready(val file: ByteArray, val madeAtMillis: Long) : HuaweiBridgeAgnss

    /** OpenBridge is not installed, or too old to make it. */
    data object Missing : HuaweiBridgeAgnss

    /** Its "Satellite data for watches" is off. */
    data object Off : HuaweiBridgeAgnss

    /** It could not make a fresh file (no network, or the public data out of date). */
    data object Failed : HuaweiBridgeAgnss
}

/** What OpenBridge gave for a watch's predicted orbits. */
sealed interface HuaweiBridgePredicted {
    /** The `HW_PGNSS_*` files, in the order to send them, made at [madeAtMillis] from Huawei's file [seedVersion]. */
    class Ready(val files: List<Pair<String, ByteArray>>, val madeAtMillis: Long, val seedVersion: String) : HuaweiBridgePredicted

    /** OpenBridge is not installed. */
    data object Missing : HuaweiBridgePredicted

    /** OpenBridge is installed but makes no predicted orbits: it is older than the version that does. */
    data object Old : HuaweiBridgePredicted

    /** Its "Predicted orbits from Huawei", or its satellite data, is off. */
    data object Off : HuaweiBridgePredicted

    /** It could not make a set that passed its check; its own screen says why. */
    data object Failed : HuaweiBridgePredicted
}

/** OpenBridge's satellite data for a watch's GPS, which OpenWatch, without internet, cannot fetch itself. */
interface HuaweiBridgeSatellites {
    fun installed(): Boolean

    /** The assistance file OpenBridge makes from public data; it may download first, so this can take seconds. */
    suspend fun agnss(): HuaweiBridgeAgnss

    /** The predicted orbits OpenBridge makes from Huawei's file and checks; it may download and convert first. */
    suspend fun predicted(): HuaweiBridgePredicted
}

/** [HuaweiBridgeSatellites] over OpenBridge's provider: its release build first, then its debug build. */
@Singleton
class AndroidHuaweiBridgeSatellites @Inject constructor(@param:ApplicationContext private val context: Context) : HuaweiBridgeSatellites {

    override fun installed(): Boolean = AUTHORITIES.any { context.packageManager.resolveContentProvider(it, 0) != null }

    override suspend fun agnss(): HuaweiBridgeAgnss {
        for (authority in AUTHORITIES) {
            if (context.packageManager.resolveContentProvider(authority, 0) == null) continue
            val answer = runCatching { context.contentResolver.call("content://$authority".toUri(), METHOD, null, null) }.getOrNull()
                ?: return HuaweiBridgeAgnss.Failed
            return when (answer.getString(STATUS)) {
                "ready" -> {
                    val file = answer.getByteArray(FILE)
                    val madeAt = answer.getLong(MADE_AT, 0L)
                    if (file == null || file.isEmpty() || madeAt <= 0) HuaweiBridgeAgnss.Failed else HuaweiBridgeAgnss.Ready(file, madeAt)
                }
                "off" -> HuaweiBridgeAgnss.Off
                else -> HuaweiBridgeAgnss.Failed
            }
        }
        return HuaweiBridgeAgnss.Missing
    }

    override suspend fun predicted(): HuaweiBridgePredicted {
        for (authority in AUTHORITIES) {
            if (context.packageManager.resolveContentProvider(authority, 0) == null) continue
            val answer = runCatching { context.contentResolver.call("content://$authority".toUri(), METHOD_PREDICTED, null, null) }
                .getOrElse { return HuaweiBridgePredicted.Failed }
                // An OpenBridge from before the predicted orbits answers no call it does not know.
                ?: return HuaweiBridgePredicted.Old
            return when (answer.getString(STATUS)) {
                "ready" -> {
                    val madeAt = answer.getLong(MADE_AT, 0L)
                    val seed = answer.getString(SEED_VERSION)
                    val files = runCatching {
                        context.contentResolver.openInputStream("content://$authority/$PREDICTED_PATH".toUri())?.use(::unzip)
                    }.getOrNull()
                    if (files == null || madeAt <= 0 || seed == null) HuaweiBridgePredicted.Failed else HuaweiBridgePredicted.Ready(files, madeAt, seed)
                }
                "off" -> HuaweiBridgePredicted.Off
                else -> HuaweiBridgePredicted.Failed
            }
        }
        return HuaweiBridgePredicted.Missing
    }

    private companion object {
        val AUTHORITIES = listOf("tech.mmarca.openvitals.bridge.satellites", "tech.mmarca.openvitals.bridge.debug.satellites")
        const val METHOD = "agnss"
        const val STATUS = "status"
        const val FILE = "HW_AGNSS_RTCM_33"
        const val MADE_AT = "made_at"
        const val METHOD_PREDICTED = "predicted"
        const val SEED_VERSION = "seed_version"
        const val PREDICTED_PATH = "predicted"
    }
}

/** The predicted orbits' files, from OpenBridge's zip; null where it holds anything else, or too much. */
internal fun unzip(stream: java.io.InputStream): List<Pair<String, ByteArray>>? {
    val files = ArrayList<Pair<String, ByteArray>>()
    var total = 0L
    ZipInputStream(stream).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!PredictedName.matches(entry.name) || files.size >= MAX_PREDICTED_FILES) return null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_PREDICTED_BYTES) return null
                out.write(buffer, 0, read)
            }
            files += entry.name to out.toByteArray()
        }
    }
    return files.takeIf { it.isNotEmpty() }
}

private val PredictedName = Regex("HW_PGNSS_[A-Z]{2,8}")
private const val MAX_PREDICTED_FILES = 8
private const val MAX_PREDICTED_BYTES = 4L * 1024 * 1024

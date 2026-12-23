package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The satellite data package kept: when it was made, and the kinds of data it holds, by tag. */
data class HuaweiEphemerisHeld(val madeAtMillis: Long, val kinds: List<String>)

/** How importing a package ended. */
enum class HuaweiEphemerisImport { IMPORTED, NOT_A_PACKAGE, UNREADABLE }

/**
 * The satellite data package the watches are served from ([HuaweiEphemerisPackage]): one for all
 * of them, copied into the app's own storage when the wearer imports it, as the watch asks for it
 * whenever it connects.
 */
@Singleton
class HuaweiEphemerisStore internal constructor(
    private val folder: File,
    private val open: (Uri) -> InputStream?,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.filesDir, FOLDER), context.contentResolver::openInputStream)

    private val file: File get() = File(folder, FILE)

    private val _held = MutableStateFlow(read()?.let(::held))
    val held: StateFlow<HuaweiEphemerisHeld?> = _held.asStateFlow()

    /** The package kept; null for none, or one that no longer reads. */
    fun read(): HuaweiEphemerisPackage? = runCatching { file.takeIf(File::isFile)?.readBytes() }.getOrNull()?.let(HuaweiEphemerisPackage::read)

    /** Keeps the package in [uri] in place of any before it. */
    fun import(uri: Uri): HuaweiEphemerisImport {
        val bytes = runCatching {
            open(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER)
                while (out.size() <= MAX_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.takeIf { it.size() <= MAX_BYTES }?.toByteArray()
            }
        }.getOrNull() ?: return HuaweiEphemerisImport.UNREADABLE
        return keep(bytes)
    }

    /** Keeps [bytes] as the package, where they are one. */
    fun keep(bytes: ByteArray): HuaweiEphemerisImport {
        val read = HuaweiEphemerisPackage.read(bytes) ?: return HuaweiEphemerisImport.NOT_A_PACKAGE
        runCatching { folder.mkdirs(); file.writeBytes(bytes) }.onFailure { return HuaweiEphemerisImport.UNREADABLE }
        _held.value = held(read)
        HuaweiLog.log("aGPS: package kept, ${read.entries.size} kind(s)")
        return HuaweiEphemerisImport.IMPORTED
    }

    private val _bridge = MutableStateFlow<Pair<HuaweiBridgeAgnss, Long>?>(null)

    /** What OpenBridge last gave, and when: for the panel. */
    val bridge: StateFlow<Pair<HuaweiBridgeAgnss, Long>?> = _bridge.asStateFlow()

    fun noteBridge(answer: HuaweiBridgeAgnss, atMillis: Long) {
        _bridge.value = answer to atMillis
    }

    private val _predicted = MutableStateFlow<Pair<HuaweiBridgePredicted, Long>?>(null)

    /** What OpenBridge last gave for the predicted orbits, and when: for the panel. */
    val predicted: StateFlow<Pair<HuaweiBridgePredicted, Long>?> = _predicted.asStateFlow()

    fun notePredicted(answer: HuaweiBridgePredicted, atMillis: Long) {
        _predicted.value = answer to atMillis
    }

    fun forget() {
        file.delete()
        _held.value = null
    }

    private fun held(read: HuaweiEphemerisPackage) = HuaweiEphemerisHeld(read.madeAtMillis, read.entries.keys.sorted())

    private companion object {
        const val FOLDER = "huawei"
        const val FILE = "ephemeris.zip"
        const val MAX_BYTES = 16 * 1024 * 1024
        const val BUFFER = 64 * 1024
    }
}

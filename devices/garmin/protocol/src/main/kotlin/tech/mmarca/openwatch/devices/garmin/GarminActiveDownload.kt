package tech.mmarca.openwatch.devices.garmin

import java.io.ByteArrayOutputStream

/**
 * One file being received: the expected size, the bytes so far, and the
 * running CRC the watch checks each chunk against.
 */
internal class ActiveDownload(val entry: GarminDirectoryEntry) {

    private var size = 0L
    private var runningCrc = 0

    /** Whether the size is known. Zero is a valid size, so [size] alone cannot tell. */
    private var begun = false

    private val data = ByteArrayOutputStream()

    val received: Int get() = data.size()
    val isComplete: Boolean get() = begun && received >= size
    val bytes: ByteArray get() = data.toByteArray()

    /** The download status carries the real size; the directory's is not authoritative. */
    fun begin(newSize: Long) {
        begun = true
        size = newSize
    }

    /** Appends a chunk after checking offset and CRC. False means skip this file. */
    fun append(chunk: GarminFileTransferData): Boolean {
        if (chunk.dataOffset != received.toLong()) return false
        val crc = GarminCrc.compute(chunk.data, initialCrc = runningCrc)
        if (crc != chunk.crc) return false
        runningCrc = crc
        data.write(chunk.data, 0, chunk.data.size)
        return true
    }

    companion object {
        /** The root listing, file index 0, as a download: it is fetched like any file. */
        fun directory(): ActiveDownload = ActiveDownload(
            entry = GarminDirectoryEntry(
                fileIndex = 0,
                type = GarminFileType.DIRECTORY,
                fileNumber = 0,
                specificFlags = 0,
                fileFlags = 0,
                fileSize = 0,
                fileDate = null,
            ),
        )
    }
}

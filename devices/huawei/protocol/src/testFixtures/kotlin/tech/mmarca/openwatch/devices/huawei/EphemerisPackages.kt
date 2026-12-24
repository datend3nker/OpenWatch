package tech.mmarca.openwatch.devices.huawei

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Satellite data packages in the layout other free tools write ([HuaweiEphemerisPackage]). */
public object EphemerisPackages {
    public const val AGNSS_TAG: String = "higeo/v1/gnssinfo?type=0x0004/HW_AGNSS"

    /** A package made at [madeAtMillis] holding [files] for [tag] in [version], under one folder. */
    public fun zip(madeAtMillis: Long, files: Map<String, ByteArray>, tag: String = AGNSS_TAG, version: Int = 3, folder: String = "5f0c1d2e"): ByteArray {
        val config = "{\"$tag\":{\"ver\":$version,\"uuid\":\"$folder\",\"files\":[${files.keys.joinToString(",") { "\"$it\"" }}]}}"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("time", madeAtMillis.toString().toByteArray())
            entry("ephemeris_config.json", config.toByteArray())
            for ((name, bytes) in files) entry("$folder/$name", bytes)
        }
        return out.toByteArray()
    }
}

package tech.mmarca.openwatch.devices.wearos

/**
 * Recognises a Wear OS watch by its advertised name: the allow-list for the
 * Pair a watch sheet. A match is not a Garmin sync watch, and is not offered
 * as a sensor either, so a family belongs here only if it runs Wear OS.
 */
object WearOsDeviceNames {

    /**
     * Explicit families only: a bare `watch` fragment would offer anything
     * named like one. A watch missing here is still claimed once the OpenWatch
     * watch app runs on it, and a device that streams a standard profile can be
     * added as a sensor. Amazfit stays out: its watches and straps run Zepp OS,
     * and can broadcast their heart rate as a strap does (issue #188).
     */
    private val smartwatchFamilies = listOf(
        Regex("galaxy\\s*watch", RegexOption.IGNORE_CASE),
        Regex("pixel\\s*watch", RegexOption.IGNORE_CASE),
        Regex("ticwatch", RegexOption.IGNORE_CASE),
        // The OnePlus Watch 2R reports no OpenWatch service in its SDP answer (issue #76).
        Regex("oneplus\\s*watch", RegexOption.IGNORE_CASE),
    )

    /** True when [name] is a known smartwatch family. */
    fun isSmartwatchName(name: String?): Boolean {
        if (name == null) return false
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return smartwatchFamilies.any { it.containsMatchIn(trimmed) }
    }
}

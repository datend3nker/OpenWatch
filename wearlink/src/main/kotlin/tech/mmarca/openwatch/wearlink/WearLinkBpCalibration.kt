package tech.mmarca.openwatch.wearlink

/**
 * The phone asking the wearer to take a cuff comparison's pulse-wave window. The link has no command channel, so the
 * request is a setting, in the existing path, and an older peer breaks nothing:
 *
 * - Out: `SET_PREF bp_calibration <value>` ([KEY]), sent only to a watch whose hello announced [CAP]: the minute (since the
 *   epoch) the wearer asked for it on the phone, or [NONE] to take the request back. The watch answers it with a quiet
 *   notification whose tap opens the "Pulse wave" measurement; the measurement itself starts only when the wearer presses
 *   its start button. A request is shown once: sending the same minute again changes nothing. An older watch refuses the key
 *   (`ERROR bad_request`); an older phone never sends it.
 * - Back: nothing of its own. The window arrives as any other pulse-wave window (`PW`, flagged on demand), and the phone
 *   pairs it with the cuff reading.
 */
object WearLinkBpCalibration {
    /** The capability a watch announces when it takes the request: it has the raw pulse signal and shows the prompt. */
    const val CAP: String = "bc"

    /** The preference key the request travels under. */
    const val KEY: String = "bp_calibration"

    const val NONE: String = "0"

    private const val MINUTE_MILLIS = 60_000L

    /** The preference value for a request made at [requestedAtMillis]. */
    fun format(requestedAtMillis: Long): String = (requestedAtMillis / MINUTE_MILLIS).coerceAtLeast(1L).toString()

    /**
     * The minute a preference value asks for: null for [NONE] (no request) and null for a value that is none at all,
     * which [isValid] tells apart.
     */
    fun parse(value: String): Long? = value.toLongOrNull()?.takeIf { it > 0L }

    /** Whether [value] is [NONE] or a request. */
    fun isValid(value: String): Boolean = value == NONE || parse(value) != null
}

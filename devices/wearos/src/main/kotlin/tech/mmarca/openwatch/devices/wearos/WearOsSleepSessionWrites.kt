package tech.mmarca.openwatch.devices.wearos

import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.core.presentation.isPermissionFailure

/**
 * Whether one sync may still write sleep sessions. Without the grant to write sleep it writes
 * none, and a session write refused for want of it ends the rest, as a withheld grant does:
 * the night's resting heart rate and every series after sleep still sync, and the card asks
 * for the grant. A refusal used to end the whole sync before the night's HRV (OpenWatch#152).
 */
internal class WearOsSleepSessionWrites(granted: Boolean) {
    var allowed: Boolean = granted
        private set

    /** Runs [write] while allowed. True when it went through; false when not allowed or refused. */
    suspend fun write(what: String, write: suspend () -> Unit): Boolean {
        if (!allowed) return false
        return try {
            write()
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error !is SecurityException && !error.isPermissionFailure()) throw error
            WearOsLog.log("$what: Health Connect refused the sleep session for want of permission")
            allowed = false
            false
        }
    }
}

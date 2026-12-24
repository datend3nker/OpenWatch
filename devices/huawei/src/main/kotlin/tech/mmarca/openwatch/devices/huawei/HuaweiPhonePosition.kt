package tech.mmarca.openwatch.devices.huawei

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** A position of the phone's, and whether it is precise: read with the precise permission, and within [HuaweiPhonePosition.PRECISE_METRES]. */
class HuaweiPhoneFix(val timeMillis: Long, val latitude: Double, val longitude: Double, val precise: Boolean)

/** Finds the phone's position for a band that asks it as it connects: the one Android last knew, else a new one, briefly. */
interface HuaweiPhonePosition {
    /** The phone's position, or null without a location permission or with none found. */
    suspend fun find(): HuaweiPhoneFix?

    companion object {
        /** How close a fix must be to count as precise; one less sure goes rounded ([HuaweiGps.roundedDegrees]). */
        const val PRECISE_METRES = 100f
    }
}

/** [HuaweiPhonePosition] from Android's location: nothing is kept, and only what the permission granted is read. */
@Singleton
class AndroidHuaweiPhonePosition @Inject constructor(@param:ApplicationContext private val context: Context) : HuaweiPhonePosition {

    override suspend fun find(): HuaweiPhoneFix? {
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!fine && !granted(Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val known = lastKnown(manager)
        val location = known?.takeIf { System.currentTimeMillis() - it.time <= RECENT_MILLIS }
            ?: fresh(manager)
            ?: known
            ?: return null
        val precise = fine && location.hasAccuracy() && location.accuracy <= HuaweiPhonePosition.PRECISE_METRES
        return HuaweiPhoneFix(location.time, location.latitude, location.longitude, precise)
    }

    // Each provider the permission does not open throws, and is passed by.
    @SuppressLint("MissingPermission")
    private fun lastKnown(manager: LocationManager): Location? =
        providers(manager).mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }

    /** A position found now, within [FRESH_MILLIS]: the fused one where Android has it, else the network's, else the GPS's. */
    @SuppressLint("MissingPermission")
    private suspend fun fresh(manager: LocationManager): Location? {
        val provider = providers(manager).firstOrNull() ?: return null
        return withTimeoutOrNull(FRESH_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                runCatching {
                    LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context)) { location ->
                        if (continuation.isActive) continuation.resume(location)
                    }
                }.onFailure { if (continuation.isActive) continuation.resume(null) }
            }
        }
    }

    private fun providers(manager: LocationManager): List<String> =
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }

    private fun granted(permission: String): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** A position Android knew this long ago is taken as it is. */
        const val RECENT_MILLIS = 30 * 60_000L

        /** How long a band's ask waits for a new position, about what the vendor's app took. */
        const val FRESH_MILLIS = 5_000L
    }
}

package tech.mmarca.openwatch.devices.librepods

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration

/**
 * AirPods and Beats through LibrePods (`me.kavishdevar.librepods`), the free app that speaks
 * Apple's accessory protocol on Android. LibrePods holds the earbuds' link, and writes each heart
 * rate the earbuds measure (AirPods Pro 3, Powerbeats Pro 2) to Health Connect, one record a
 * reading, as it comes. OpenWatch opens no link to the earbuds: it reads those records back.
 */
object LibrePods {
    /** The family's persisted name. */
    const val FAMILY_ID = "LIBREPODS"

    val INTEGRATION = DeviceIntegration(FAMILY_ID)

    /** A pair of earbuds: a kind of its own, so no screen takes it for a strap or a watch. */
    val EARBUDS = BleDeviceKind("EARBUDS")

    /** LibrePods' package: the data origin of the records it writes. */
    const val PACKAGE = "me.kavishdevar.librepods"

    /**
     * The service Apple's accessory protocol runs on, as an AirPods or Beats bond lists it: what
     * LibrePods finds the earbuds by, and so what this family does.
     */
    const val ACCESSORY_SERVICE = "74ec2172-0bad-4d01-8f77-997b2be0722a"

    /** Whether [device] is a pair of earbuds LibrePods reaches: a bond that lists the accessory service. */
    fun isEarbuds(device: BleDiscoveredDevice): Boolean = ACCESSORY_SERVICE in device.classicServiceUuids
}

/** Whether LibrePods is installed. */
fun interface LibrePodsApp {
    fun isInstalled(): Boolean
}

/** Asks the package manager, which shows LibrePods because the module's manifest names it. */
class InstalledLibrePodsApp @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : LibrePodsApp {
    override fun isInstalled(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(LibrePods.PACKAGE, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(LibrePods.PACKAGE, 0)
        }
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

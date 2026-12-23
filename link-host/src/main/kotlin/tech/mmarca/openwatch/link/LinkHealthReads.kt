package tech.mmarca.openwatch.link

import android.content.Context
import android.content.pm.PackageManager
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.StepsRecord
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openlink.host.OpenLinkCaller

/**
 * The live types an app connected over OpenLink may read from Health Connect itself, by the
 * grants Android holds for it now. A device's readings that come out of Health Connect go only to
 * such an app ([LinkLiveSessions.subscribe]).
 */
@Singleton
class LinkHealthReads(private val granted: (permission: String, packageName: String) -> Boolean) {
    @Inject
    constructor(@ApplicationContext context: Context) : this({ permission, packageName ->
        context.packageManager.checkPermission(permission, packageName) == PackageManager.PERMISSION_GRANTED
    })

    fun of(caller: OpenLinkCaller): Set<OpenLinkSampleType> =
        ReadPermissions.filterValues { granted(it, caller.packageName) }.keys

    private companion object {
        val ReadPermissions = mapOf(
            OpenLinkSampleType.HEART_RATE to HealthPermission.getReadPermission(HeartRateRecord::class),
            OpenLinkSampleType.STEPS to HealthPermission.getReadPermission(StepsRecord::class),
            OpenLinkSampleType.POWER to HealthPermission.getReadPermission(PowerRecord::class),
        )
    }
}

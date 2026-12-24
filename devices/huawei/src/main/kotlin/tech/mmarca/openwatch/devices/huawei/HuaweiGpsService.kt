package tech.mmarca.openwatch.devices.huawei

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationListener
import android.location.LocationManager
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.devices.core.R as CoreR

/** [HuaweiGpsDriver] as the app runs it: [HuaweiGpsService]. */
@Singleton
class HuaweiGpsServiceDriver @Inject constructor(@param:ApplicationContext private val context: Context) : HuaweiGpsDriver {
    override fun start() {
        runCatching { context.startForegroundService(Intent(context, HuaweiGpsService::class.java)) }
            .onFailure { HuaweiLog.log("gps service not started: ${it::class.simpleName}") }
    }

    override fun stop() {
        runCatching { context.stopService(Intent(context, HuaweiGpsService::class.java)) }
    }
}

/**
 * The phone's GPS for a band's workout: a location foreground service, started when a band
 * asks for the phone's location and stopped when no band asks any more. Each fix, once a
 * second, goes to [HuaweiGpsRelay]; none is kept. Its notification says the location is in use.
 */
@AndroidEntryPoint
class HuaweiGpsService : Service() {

    @Inject
    lateinit var relay: HuaweiGpsRelay

    private val listener = LocationListener { location ->
        relay.onFix(
            HuaweiGpsFix(
                timeMillis = location.time,
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = location.altitude.takeIf { location.hasAltitude() },
                speed = location.speed.takeIf { location.hasSpeed() },
                bearing = location.bearing.takeIf { location.hasBearing() },
                accuracy = location.accuracy.takeIf { location.hasAccuracy() },
            ),
        )
    }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.huawei_gps_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    // The type is an inlined constant that ServiceCompat drops below Android 10, where none is needed.
    @SuppressLint("MissingPermission", "InlinedApi")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        }
        if (started.isFailure || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            HuaweiLog.log("gps service could not start: ${started.exceptionOrNull()?.let { it::class.simpleName } ?: "no permission"}")
            stopSelf()
            return START_NOT_STICKY
        }
        val locations = getSystemService(LocationManager::class.java)
        runCatching { locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MILLIS, 0f, listener, Looper.getMainLooper()) }
            .onFailure {
                HuaweiLog.log("gps updates refused: ${it::class.simpleName}")
                stopSelf()
            }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(listener) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(CoreR.drawable.ic_stat_activity_recording)
            .setContentTitle(getString(R.string.huawei_gps_notification))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private companion object {
        const val CHANNEL_ID = "band_workout_gps"
        const val NOTIFICATION_ID = 2061
        const val INTERVAL_MILLIS = 1_000L
    }
}

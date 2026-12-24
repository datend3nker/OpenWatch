package tech.mmarca.openwatch.link

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * The platform half of the phone's positions for a training another app started: a foreground service of type location
 * that runs only while the phone has taken such a training over from a watch that went out of reach, or gives the watch
 * its positions (phone GPS), started and stopped by [AndroidPhoneLocationSource] through [SharedPhoneLocation]. It listens to the GPS provider of Android's own LocationManager (no Google Play
 * services, no network) and hands each position to [PhoneRecordingHub]. Positions stay on the
 * user's own devices: they are added up to figures for the app that started the training, or sent to the user's watch.
 */
class PhoneRecordingService : Service() {

    private var manager: LocationManager? = null

    // The provider callbacks have no default body below Android 11: all are overridden.
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = PhoneRecordingHub.deliver(location.toFix())

        @Deprecated("Never called from Android 10 and later; the abstract method below Android 11.")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.phone_recording_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val inForeground = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), TYPE_LOCATION)
        }.isSuccess
        val listening = inForeground && hasLocationGrant(this) && runCatching {
            val locations = getSystemService(LocationManager::class.java)
            manager = locations
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, UPDATE_MILLIS, UPDATE_METERS, listener, Looper.getMainLooper())
        }.isSuccess
        if (!listening) {
            PhoneRecordingHub.failed()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        manager?.removeUpdates(listener)
        manager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(tech.mmarca.openwatch.devices.core.R.drawable.ic_stat_activity_recording)
            .setContentTitle(getString(R.string.phone_recording_title))
            .setContentText(getString(R.string.phone_recording_text))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun Location.toFix() = PhoneFix(
        atMillis = System.currentTimeMillis(),
        latitude = latitude,
        longitude = longitude,
        altitudeMeters = if (hasAltitude()) altitude else null,
        accuracyMeters = if (hasAccuracy()) accuracy else null,
        speedMetersPerSecond = if (hasSpeed()) speed else null,
    )

    companion object {
        /** `ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION`, which the compiler would inline above API 29; below it the type is ignored. */
        private const val TYPE_LOCATION = 0x00000008
        private const val CHANNEL_ID = "phone_recording"
        private const val NOTIFICATION_ID = 2071
        private const val UPDATE_MILLIS = 1_000L
        private const val UPDATE_METERS = 0f

        internal fun hasLocationGrant(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}

/** Where the service's positions go: the one session that took the phone over (there is one training at a time). */
internal object PhoneRecordingHub {
    @Volatile
    private var onFix: ((PhoneFix) -> Unit)? = null

    @Volatile
    private var onFailed: (() -> Unit)? = null

    fun attach(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit) {
        this.onFix = onFix
        this.onFailed = onFailed
    }

    fun detach() {
        onFix = null
        onFailed = null
    }

    fun deliver(fix: PhoneFix) {
        onFix?.invoke(fix)
    }

    fun failed() {
        onFailed?.invoke()
    }
}

/**
 * Starts and stops [PhoneRecordingService]. Without the location grant nothing starts. The service is a foreground
 * one: Android may refuse to start it from the background (Android 12 and later), which is told as [PhoneLocationSource.Start.REFUSED].
 */
internal class AndroidPhoneLocationSource(private val context: Context) : PhoneLocationSource {

    override fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit): PhoneLocationSource.Start {
        if (!PhoneRecordingService.hasLocationGrant(context)) return PhoneLocationSource.Start.NO_PERMISSION
        PhoneRecordingHub.attach(onFix, onFailed = { PhoneRecordingHub.detach(); onFailed() })
        val started = runCatching { context.startForegroundService(Intent(context, PhoneRecordingService::class.java)) }.isSuccess
        if (!started) PhoneRecordingHub.detach()
        return if (started) PhoneLocationSource.Start.STARTED else PhoneLocationSource.Start.REFUSED
    }

    override fun stop() {
        PhoneRecordingHub.detach()
        runCatching { context.stopService(Intent(context, PhoneRecordingService::class.java)) }
    }
}

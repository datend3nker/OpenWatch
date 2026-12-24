package tech.mmarca.openwatch.devices.huawei

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The phone's calendar on the bands that have it switched on ([HuaweiStore.calendar]): sent when
 * a link is held, again when the calendar changes, and every few hours as the days move on.
 * Cancelled and declined events are not sent. Read only with the calendar permission; nothing
 * is kept on the phone but what the last sync sent, for the next one's changes.
 */
@Singleton
class HuaweiCalendarRelay @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: HuaweiStore,
) : HuaweiBandListener {

    private val log = HuaweiLog

    override fun handles(packet: HuaweiPacket): Boolean = false

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) = Unit

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        val phoneId = store.identity(device.id)?.androidId ?: return
        val calendar = HuaweiCalendarSync(link, store.capabilities(device.id), phoneId)
        if (!calendar.available) return
        changes().collect {
            if (!store.calendar(device.id) || !permitted()) return@collect
            val sent = calendar.sync({ days -> events(days) }) { file -> HuaweiFileUpload(link).upload(file) }
            log.log(if (sent) "calendar sent" else "calendar unchanged")
        }
    }

    /** Sends the calendar again on every held link: the wearer just switched it on, or granted the permission. */
    fun syncNow() {
        asked.tryEmit(Unit)
    }

    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A tick at once, when asked, after each change to the phone's calendar, and every few hours. */
    private fun changes(): Flow<Unit> = merge(asked, calendarChanges(), ticks()).onStart { emit(Unit) }.conflate()

    private fun calendarChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        // Without the permission there is nothing to watch; a grant later is picked up by syncNow and the ticks.
        val watching = permitted() &&
            runCatching { context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }.isSuccess
        awaitClose { if (watching) context.contentResolver.unregisterContentObserver(observer) }
    }

    private fun ticks(): Flow<Unit> = flow {
        while (true) {
            delay(RESYNC_MILLIS)
            emit(Unit)
        }
    }

    private fun permitted(): Boolean = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** The occurrences in the next [days] days, soonest first, without the cancelled and the declined. */
    private fun events(days: Int): List<HuaweiCalendarEvent> {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString())
            .appendPath((now + days.coerceIn(1, MAX_DAYS) * DAY_MILLIS).toString())
            .build()
        val columns = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.CALENDAR_COLOR,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val events = ArrayList<HuaweiCalendarEvent>()
        runCatching {
            context.contentResolver.query(uri, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getInt(10) == CalendarContract.Instances.STATUS_CANCELED) continue
                    if (cursor.getInt(11) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    events += HuaweiCalendarEvent(
                        eventId = cursor.getLong(0),
                        beginMillis = cursor.getLong(1),
                        endMillis = cursor.getLong(2),
                        allDay = cursor.getInt(3) == 1,
                        title = cursor.getString(4).orEmpty(),
                        location = cursor.getString(5).orEmpty(),
                        description = cursor.getString(6).orEmpty(),
                        calendarId = cursor.getLong(7).toString(),
                        calendarName = cursor.getString(8).orEmpty(),
                        calendarColor = cursor.getInt(9),
                    )
                }
            }
        }.onFailure { log.log("calendar not read: ${it::class.simpleName}") }
        return events
    }

    private companion object {
        const val DAY_MILLIS = 86_400_000L
        const val MAX_DAYS = 30
        const val RESYNC_MILLIS = 6 * 60 * 60 * 1000L
    }
}

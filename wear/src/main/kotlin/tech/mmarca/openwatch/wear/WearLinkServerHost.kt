package tech.mmarca.openwatch.wear

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import tech.mmarca.openwatch.wearlink.DaySummary
import tech.mmarca.openwatch.wearlink.Page
import tech.mmarca.openwatch.wearlink.WearLinkConnection
import tech.mmarca.openwatch.wearlink.WearLinkNotifications
import tech.mmarca.openwatch.wearlink.WearLinkFasting
import tech.mmarca.openwatch.wearlink.WearLinkHardware
import tech.mmarca.openwatch.wearlink.WearLinkPlans
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions
import tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WearLinkRequestHandler
import tech.mmarca.openwatch.wearlink.WearLinkShadow
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl
import tech.mmarca.openwatch.wearlink.WearLinkServer
import tech.mmarca.openwatch.wearlink.WearLinkSettings
import tech.mmarca.openwatch.wearlink.WearLinkSince

/**
 * Hosts the RFCOMM listener and runs `WearLinkServer` for every phone that
 * connects, one thread per connection. All the protocol lives in
 * `:wearlink`; this class is the Bluetooth around it and the hands the
 * store to its request handler.
 */
class WearLinkServerHost(
    private val adapter: () -> BluetoothAdapter?,
    trust: WearTrustStore,
    store: MetricStore,
    live: LiveHeartRate,
    /** Whether the watch has any source of a night-time HRV window. */
    hrvAvailable: () -> Boolean,
    /** Whether the watch has a skin-temperature source, a sensor of its own or a vendor's platform. */
    skinAvailable: () -> Boolean,
    /** Whether the watch has a source of SpO2. */
    spo2Available: () -> Boolean,
    /** Whether the watch records ECGs or still keeps one. */
    ecgAvailable: () -> Boolean,
    /** The phone reported the wearer active at the given time. Called on the link's thread. */
    onPhoneActive: (Long) -> Unit,
    /** The watch's settings as the phone reads them. Called on the link's thread. */
    heldPreferences: () -> Map<String, String>,
    /** Applies a setting from the phone; false when refused. Called on the link's thread. */
    setPreference: (key: String, value: String) -> Boolean,
    /** The finished workouts the phone pulls. Called on the link's thread. */
    workouts: (sinceEpochMillis: Long, limit: Int) -> Page<WearLinkWorkout>,
    /** Keeps the phone's figures for a day (`PUT_DAY`); false when refused. Called on the link's thread. */
    putDay: (DaySummary) -> Boolean,
    /** Keeps a line of the phone's workout plans (`PLAN_PUT`, `PLAN_KEEP`); false when refused. Called on the link's thread. */
    putPlan: (WearLinkPlans.Line) -> Boolean,
    /** Shows, replaces and takes down the phone's notifications (`NT_PUT`, `NT_DEL`, `NT_KEEP`). Called on the link's threads. */
    notifications: PhoneNotifications,
    /** A workout recorded for an app on the phone ([WearLinkWorkoutControl]). Called on the link's thread. */
    workoutControl: (WearLinkWorkoutControl.Control, requestWaiting: () -> Boolean) -> WearLinkWorkoutControl.State,
    /** A part of a shadow training's reference ([WearLinkShadow]); false when it does not fit. Called on the link's thread. */
    workoutShadow: (WearLinkShadow.Part) -> Boolean = { false },
    /** The figures of the running workout for `live`, from memory. Called on the link's thread. */
    workoutLive: (WearLinkWorkoutControl.Control) -> WearLinkWorkoutControl.LiveAnswer,
    /** The watch has a GPS receiver, for a recorded workout's route. */
    hasGps: () -> Boolean = { false },
    private val localName: () -> String,
    private val state: WearLinkState,
    /** What the watch is built of (`GET_HW`), for a report of a watch the app does not know. Called on the link's thread. */
    hardwareReport: () -> WearLinkHardware.Report? = { null },
    /** The settings the phone shows, as the watch describes them (`GET_SETS`). Called on the link's thread. */
    describedSettings: () -> List<WearLinkSettings.Setting> = { emptyList() },
    /** One request about the fasting timer ([WearLinkFasting]), null where refused. Called on the link's thread. */
    fasting: (peerAddress: String, request: WearLinkFasting.Request) -> List<String>? = { _, _ -> null },
) {
    private val server = WearLinkServer(
        trust,
        Handler(store, live, hrvAvailable, skinAvailable, spo2Available, ecgAvailable, onPhoneActive, heldPreferences, setPreference, workouts, putDay, putPlan, notifications, workoutControl, workoutLive, hasGps, localName, hardwareReport, describedSettings, fasting, workoutShadow),
    )

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null
    private val isListening = AtomicBoolean(false)

    /** Bumped per listener start, so a thread that is shutting down cannot stop its successor. */
    private val generation = AtomicInteger(0)

    fun start() {
        if (isListening.getAndSet(true)) return
        val mine = generation.incrementAndGet()
        Thread({ listen(mine) }, "WearLinkServerHost").start()
    }

    fun stop() {
        isListening.set(false)
        // Unblocks accept(); the listener thread then exits.
        runCatching { serverSocket?.close() }
        state.update { it.copy(listening = false) }
    }

    private fun listen(mine: Int) {
        var socket: BluetoothServerSocket? = null
        try {
            val adapter = adapter()
            if (adapter == null || !adapter.isEnabled) {
                // The state receiver starts it again once Bluetooth is on.
                Log.w(TAG, "Bluetooth unavailable or disabled")
                return
            }
            val server = try {
                adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, WearLinkProtocol.SERVICE_UUID)
            } catch (e: SecurityException) {
                Log.e(TAG, "Missing Bluetooth permission for RFCOMM server", e)
                return
            }
            socket = server
            serverSocket = server
            state.update { it.copy(listening = true) }
            Log.i(TAG, "Listening on ${WearLinkProtocol.SERVICE_UUID}")
            while (isListening.get() && generation.get() == mine) {
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    if (isListening.get()) Log.e(TAG, "Accept failed", e)
                    break
                }
                serveOnThread(client)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Cannot start the listener", e)
        } finally {
            runCatching { socket?.close() }
            if (serverSocket === socket) serverSocket = null
            if (generation.get() == mine) {
                isListening.set(false)
                state.update { it.copy(listening = false) }
            }
        }
    }

    private fun serveOnThread(socket: BluetoothSocket) {
        Thread({
            val address = runCatching { socket.remoteDevice.address }.getOrNull() ?: "unknown"
            val connection = try {
                WearLinkConnection(socket.inputStream, socket.outputStream, address) { socket.close() }
            } catch (e: IOException) {
                Log.w(TAG, "No streams for the phone link: ${e::class.java.simpleName}")
                runCatching { socket.close() }
                return@Thread
            }
            state.update { it.copy(activeClients = server.activeClients + 1) }
            val outcome = server.serve(connection)
            state.update { it.copy(activeClients = server.activeClients) }
            Log.i(TAG, "Served the phone link: $outcome")
        }, "WearLinkServerHost-client").start()
    }

    private class Handler(
        private val store: MetricStore,
        private val live: LiveHeartRate,
        private val hrvAvailable: () -> Boolean,
        private val skinAvailable: () -> Boolean,
        private val spo2Available: () -> Boolean,
        private val ecgAvailable: () -> Boolean,
        private val onPhoneActive: (Long) -> Unit,
        private val heldPreferences: () -> Map<String, String>,
        private val setPreference: (String, String) -> Boolean,
        private val workouts: (Long, Int) -> Page<WearLinkWorkout>,
        private val putDay: (DaySummary) -> Boolean,
        private val putPlan: (WearLinkPlans.Line) -> Boolean,
        private val notifications: PhoneNotifications,
        private val workoutControl: (WearLinkWorkoutControl.Control, () -> Boolean) -> WearLinkWorkoutControl.State,
        private val workoutLive: (WearLinkWorkoutControl.Control) -> WearLinkWorkoutControl.LiveAnswer,
        private val hasGps: () -> Boolean,
        private val localName: () -> String,
        private val hardwareReport: () -> WearLinkHardware.Report?,
        private val describedSettings: () -> List<WearLinkSettings.Setting>,
        private val fasting: (String, WearLinkFasting.Request) -> List<String>?,
        private val workoutShadow: (WearLinkShadow.Part) -> Boolean,
    ) : WearLinkRequestHandler {
        override fun localName(): String = localName.invoke()

        /**
         * Whether the phone takes a body composition's every value, kept for the next measurement,
         * and whether it listens for the wrist's actions, which its notifications' actions wait on.
         */
        override fun phoneCapabilities(peerAddress: String, capabilities: Set<String>) {
            store.setState(PHONE_BODY_COMPOSITION_STATE, if (WearLinkProtocol.CAP_BODY_COMPOSITION in capabilities) "1" else "0")
            notifications.phoneCapabilities(peerAddress, capabilities)
        }

        override fun capabilities(): Set<String> = capabilitiesFor(
            liveHeartRate = live.hasSensor,
            hrvAvailable = hrvAvailable(),
            skinAvailable = skinAvailable(),
            spo2Available = spo2Available(),
            ecgAvailable = ecgAvailable(),
            hasGps = hasGps(),
        )

        /** A series the watch announces, answered by its store's sequence numbers. */
        override fun seriesSince(key: String, cursor: String, limit: Int): WearLinkSince.Page? {
            val metric = WearMetrics.SERIES.firstOrNull { it.key == key }?.takeIf { key in capabilities() } ?: return null
            val after = when (val position = WearLinkSince.position(cursor, store.storeId)) {
                is WearLinkSince.Position.AfterSeq -> position.seq
                is WearLinkSince.Position.AfterTime -> store.seqBeforeNewerThan(metric, position.epochMillis)
            }
            val changes = store.changes(metric, after, limit)
            return WearLinkSince.Page(changes.lines, changes.more, WearLinkSince.cursor(store.storeId, changes.lastSeq))
        }

        override fun phoneActive(epochMillis: Long) = onPhoneActive(epochMillis)

        override fun workoutsSince(sinceEpochMillis: Long, limit: Int): Page<WearLinkWorkout> = workouts(sinceEpochMillis, limit)

        override fun heldPreferences(): Map<String, String> = heldPreferences.invoke()

        override fun setPreference(key: String, value: String): Boolean = setPreference.invoke(key, value)

        override fun hardwareReport(): WearLinkHardware.Report? = hardwareReport.invoke()

        override fun describedSettings(): List<WearLinkSettings.Setting> = describedSettings.invoke()

        override fun fasting(peerAddress: String, request: WearLinkFasting.Request): List<String>? = fasting.invoke(peerAddress, request)

        override fun putDay(day: DaySummary): Boolean = putDay.invoke(day)

        override fun putPlan(line: WearLinkPlans.Line): Boolean = putPlan.invoke(line)

        override fun putNotification(peerAddress: String, line: WearLinkNotifications.PutLine): Boolean = notifications.put(peerAddress, line)

        override fun deleteNotification(peerAddress: String, id: Int) = notifications.delete(peerAddress, id)

        override fun keepNotifications(peerAddress: String, line: WearLinkNotifications.KeepLine): Boolean = notifications.keep(peerAddress, line)
        override fun workoutControl(control: WearLinkWorkoutControl.Control): WearLinkWorkoutControl.State = workoutControl.invoke(control) { false }

        override fun workoutControl(control: WearLinkWorkoutControl.Control, requestWaiting: () -> Boolean): WearLinkWorkoutControl.State =
            workoutControl.invoke(control, requestWaiting)

        override fun workoutShadow(part: WearLinkShadow.Part): Boolean = workoutShadow.invoke(part)

        override fun workoutLive(control: WearLinkWorkoutControl.Control): WearLinkWorkoutControl.LiveAnswer = workoutLive.invoke(control)

        override fun liveHeartRate(seconds: Int, emit: (WearLinkProtocol.HeartRateSample) -> Unit): Int =
            live.window(seconds, emit)
    }

    internal companion object {
        /**
         * "1" once the phone last connected announced it knows the entry tokens of a body composition's lean mass and
         * body water (`bc`), "0" when it did not, none before any phone did.
         */
        const val PHONE_BODY_COMPOSITION_STATE = "phone_body_composition"

        /**
         * What the link announces for a watch with these sensors: every metric
         * key less what no available source can back. Skin and SpO2 gate apart
         * — Pixel's raw skin sensor announces `sk` without `o2`. Pure, the
         * seam the unit tests hold; the sensors themselves need a watch.
         */
        internal fun capabilitiesFor(
            liveHeartRate: Boolean,
            hrvAvailable: Boolean,
            skinAvailable: Boolean,
            spo2Available: Boolean,
            ecgAvailable: Boolean = false,
            hasGps: Boolean = false,
        ): Set<String> =
            WearMetrics.ALL.mapTo(LinkedHashSet()) { it.key }.apply {
                if (liveHeartRate) add(WearLinkProtocol.CAP_LIVE_HEART_RATE)
                if (!hrvAvailable) {
                    remove(WearLinkProtocol.CAP_HRV)
                    remove(WearLinkProtocol.CAP_RESPIRATORY_RATE)
                    remove(WearLinkProtocol.CAP_PULSE_WAVE)
                }
                if (!skinAvailable) remove(WearLinkProtocol.CAP_SKIN_TEMPERATURE)
                if (!spo2Available) remove(WearLinkProtocol.CAP_SPO2)
                if (!ecgAvailable) {
                    remove(WearLinkProtocol.CAP_ECG)
                    remove(WearLinkProtocol.CAP_ECG_TRACE)
                }
                add(WearLinkProtocol.CAP_PHONE_ACTIVE)
                add(WearLinkProtocol.CAP_PREFERENCES)
                add(WearLinkProtocol.CAP_DAY_SUMMARY)
                add(WearLinkProtocol.CAP_PLANS)
                add(WearLinkFasting.CAP)
                add(WearLinkNapQuestions.CAP)
                add(WearLinkWokeQuestion.CAP)
                if (hrvAvailable) add(WearLinkBpCalibration.CAP)
                // Shown by the system: a watch without the notification grant takes them and shows nothing.
                add(WearLinkProtocol.CAP_NOTIFICATIONS)
                add(WearLinkProtocol.CAP_HARDWARE)
                add(WearLinkSettings.CAPABILITY)
                add(WearLinkWorkoutControl.CAPABILITY)
                if (hasGps) {
                    add(WearLinkWorkoutControl.CAPABILITY_GPS)
                    add(WearLinkWorkoutControl.CAPABILITY_PHONE_GPS)
                    add(WearLinkShadow.CAPABILITY)
                }
                add(WearLinkWorkoutControl.CAPABILITY_GOAL)
                add(WearLinkWorkoutControl.CAPABILITY_STEPS)
                add(WearLinkWorkoutControl.CAPABILITY_LIVE)
                add(WearLinkWorkoutControl.CAPABILITY_NEXT)
                add(WearLinkWorkoutControl.CAPABILITY_PROFILE)
                add(WearLinkWorkoutControl.CAPABILITY_SNOW)
                // The metric list holds the workouts' pauses and route too; only the header key is a capability.
                remove("wp")
                remove("wr")
            }

        private const val TAG = "WearLinkServerHost"
        private const val SERVICE_NAME = "OpenWatchWearApp"
    }
}

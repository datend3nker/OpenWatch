package tech.mmarca.openwatch.devices.garmin

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DefaultDispatcherProvider
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.WatchNotificationPrefsStore
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.devices.core.findphone.FindPhoneRinger
import tech.mmarca.openwatch.devices.core.pairing.CompanionPresenceObserver
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncController
import tech.mmarca.openwatch.devices.core.sync.SyncTrigger
import tech.mmarca.openwatch.devices.notifications.NotificationActions
import tech.mmarca.openwatch.devices.notifications.NotificationMsg
import tech.mmarca.openwatch.devices.notifications.NotificationSink
import tech.mmarca.openwatch.devices.notifications.PendingNotifications
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The seam between Android's notification listener and the Garmin stack:
 * queue what the listener hands over, drain the queue, resolve the paired
 * watch, convert each notification, and have [NotificationActions] perform
 * what the wearer chose. Reads the registry and its own queue, writes
 * nothing. Runs on a single-threaded scope: the forwarder assumes it.
 */
@Singleton
class GarminNotificationBridge @Inject constructor(
    private val settings: WatchNotificationPrefsStore,
    @ApplicationContext private val context: Context,
    private val deviceRepository: DeviceRegistry,
    private val findPhoneRinger: FindPhoneRinger,
    private val weatherStore: tech.mmarca.openwatch.devices.weather.WeatherStore,
    private val agpsStore: GarminAgpsStore,
    private val calendarSource: GarminCalendarSource,
    private val stateStore: GarminDeviceStateStore,
    private val syncService: GarminWatchSyncService,
    private val locationSource: GarminPhoneLocationSource,
    private val foregroundGate: tech.mmarca.openwatch.core.performance.AppForegroundGate,
    private val realtimeStore: GarminRealtimeStore,
    private val musicRelay: GarminMusicRelay,
    private val hydrationStore: GarminHydrationStore,
    @ApplicationScope appScope: CoroutineScope,
    private val radioLeases: RadioLeaseRegistry,
    // Lazy: the controller reaches the sync ports, and the bridge must not wait on them at start.
    private val syncController: dagger.Lazy<DeviceSyncController>,
    private val notificationActions: NotificationActions,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    private val traces: GarminSyncTraces = GarminSyncTraces(),
) : CompanionPresenceObserver, NotificationSink {

    private companion object {
        /** What a live link streams. The watch offers more on the same mechanism. */
        val LIVE_SERVICES = setOf(
            GarminRealtimeService.HEART_RATE,
            GarminRealtimeService.STEPS,
        )
    }

    /** Sequential on purpose. `limitedParallelism(1)` is FIFO. */
    private val scope = appScope + dispatchers.default.limitedParallelism(1)

    /** What the listener handed over and the forwarder has not taken yet: this family's own queue. */
    private val pending = PendingNotifications()

    private var forwarder: GarminNotificationForwarder? = null

    /** The address the current forwarder was built for. */
    private var forwarderAddress: String? = null

    /** Whether the current forwarder holds the link companion-style. */
    private var forwarderCompanion: Boolean = false

    private val identity = GarminPhoneIdentity()

    /**
     * Devices whose live streams a recording session holds on (OpenLink), whatever the
     * user's live-readings switch says. In memory: a session dies with the process.
     */
    private val sessionHolds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        // The relay follows the player; the link is here.
        musicRelay.onState = { state -> scope.launch { forwarder?.pushMusic(state) } }
    }

    /** Called by the listener service with each notification it kept. Thread-safe. */
    override fun onNotification(message: NotificationMsg) {
        pending.offer(message)
        scope.launch { drain() }
    }

    /** Called after the configuration changed. Off or unpaired tears the link down. */
    override fun onConfigChanged() {
        scope.launch {
            // A setting can only narrow forwarding when it changes, so what was buffered is suspect.
            if (!settings.enabled) pending.clear()
            val current = forwarder ?: return@launch
            if (!settings.enabled || forwarderAddress != pairedWatchAddress()) {
                GarminLog.log("[GARMIN-NOTIFY] configuration changed; stopping the forwarder")
                dropForwarder()
            }
        }
    }

    /** Moves everything the listener handed over into the forwarder. */
    private fun drain() {
        val taken = pending.takeAll()
        if (taken.isEmpty()) return
        val target = forwarderFor(pairedWatchAddress()) ?: run {
            GarminLog.log("[GARMIN-NOTIFY] no Garmin watch paired; nothing to forward to")
            return
        }
        GarminLog.log("[GARMIN-NOTIFY] draining ${taken.size} notification(s)")
        for (message in taken) {
            if (message.removed) {
                target.withdraw(message.id)
            } else {
                target.post(toNotification(message))
            }
        }
    }

    /** Posts an app-made notification (CoMaps guidance). A stable id makes each repost a MODIFY. */
    fun postNavigation(notification: GarminNotification) {
        scope.launch {
            val target = forwarderFor(pairedWatchAddress()) ?: run {
                GarminLog.log("[GARMIN-NAV] no Garmin watch paired; nothing to show guidance on")
                return@launch
            }
            target.post(notification)
        }
    }

    fun withdrawNavigation(notificationId: Long) {
        scope.launch {
            // Building a forwarder to withdraw nothing would open a link for no reason.
            forwarder?.withdraw(notificationId)
        }
    }

    /** The registered watch at [address], or null. */
    private fun deviceFor(address: String): BleSensorDevice? =
        deviceRepository.devices.firstOrNull { it.address.equals(address, ignoreCase = true) }

    /** The paired Garmin watch's address, or null. */
    override fun hasTarget(): Boolean = pairedWatchAddress() != null

    private fun pairedWatchAddress(): String? =
        deviceRepository.devices.firstOrNull { it.isGarmin }?.address

    /** Tears the held link down. Live readings die with the link that produced them. */
    private fun dropForwarder() {
        forwarder?.dispose()
        forwarder = null
        forwarderAddress = null
        forwarderCompanion = false
        realtimeStore.clear()
    }

    private fun forwarderFor(
        address: String?,
        companion: Boolean = false,
    ): GarminNotificationForwarder? {
        if (address == null) return null
        val current = forwarder
        // A companion forwarder serves plain notifications too. Only a plain one is replaced
        // when the companion link is wanted, because it idles away. Anything else
        // reconnects per notification.
        if (current != null && forwarderAddress == address && (forwarderCompanion || !companion)) {
            return current
        }
        // The watch changed under a live forwarder.
        if (current != null) dropForwarder()
        val created = GarminNotificationForwarder(
            scope = scope,
            address = address,
            phoneName = identity.bluetoothName,
            manufacturer = identity.manufacturer,
            model = identity.model,
            lease = RegistryGarminRadioLease(radioLeases),
            openLink = { request ->
                GarminBleNotificationLink.open(context, scope, request, highMtu = stateStore.highMtu(request.address))
            },
            onAction = ::performAction,
            appLabel = ::appLabel,
            trace = traces.of(address),
            onFindPhone = { seconds -> findPhoneRinger.start(seconds) },
            onFindPhoneCancel = { findPhoneRinger.stop() },
            weatherProvider = { weatherStore.freshSnapshot() },
            agpsSource = agpsStore.source(),
            hydration = deviceFor(address)?.let { hydrationStore.log(it.id) },
            calendarProvider = { begin, end ->
                val device = deviceFor(address)
                if (device != null && stateStore.calendarSync(device.id)) {
                    calendarSource.events(begin, end)
                } else {
                    null
                }
            },
            heldSyncOwner = deviceFor(address)?.let { device ->
                syncService.heldSyncOwner(device) { syncAnnouncedFile(address) }
            },
            locationProvider = { locationSource.lastKnown() },
            hostForeground = { foregroundGate.isForeground },
            realtimeServices = {
                val device = deviceFor(address)
                if (device != null && (stateStore.liveReadings(device.id) || device.id in sessionHolds)) {
                    LIVE_SERVICES
                } else {
                    emptySet()
                }
            },
            onRealtimeReading = { reading -> deviceFor(address)?.let { realtimeStore.record(it.id, reading) } },
            music = musicRelay,
            setupWizardPending = {
                deviceFor(address)
                    ?.let { stateStore.setupWizardPending(it.id) } == true
            },
            onSetupWizardCompleted = {
                deviceFor(address)
                    ?.let { stateStore.setSetupWizardPending(it.id, false) }
            },
            // A companion forwarder never idles away: its link is the feature.
            onIdle = if (companion) {
                null
            } else {
                {
                    scope.launch { dropForwarder() }
                }
            },
        )
        forwarder = created
        forwarderCompanion = companion
        forwarderAddress = address
        return created
    }

    // Companion mode: the held link the watch was designed around.

    /** Restores companion mode after a process start. */
    fun onAppStart() {
        // Garmin watches hold their online errands until the companion is active.
        scope.launch {
            foregroundGate.foregroundFlow.collect { foreground ->
                val where = if (foreground) "foreground" else "background"
                GarminLog.log("[GARMIN-COMPANION] app is in the $where")
                forwarder?.setHostForeground(foreground)
            }
        }
        scope.launch {
            val device = deviceRepository.devices.firstOrNull {
                it.isGarmin && stateStore.stayConnected(it.id)
            } ?: return@launch
            observePresence(device.address)
            ensureCompanionLink()
        }
    }

    /**
     * Asks the OS to wake this app when the device advertises. The held link is the other half.
     * The app's manifest declares REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE; this module's lint
     * cannot see it.
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun observePresence(address: String) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        runCatching {
            val manager = context.getSystemService(
                android.companion.CompanionDeviceManager::class.java,
            ) ?: return
            @Suppress("DEPRECATION")
            manager.startObservingDevicePresence(address)
            GarminLog.log("[GARMIN-COMPANION] observing presence of $address")
        }.onFailure {
            // No association: companion mode still works while the app lives.
            GarminLog.log("[GARMIN-COMPANION] presence observation refused: $it")
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun stopObservingPresence(address: String) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        runCatching {
            val manager = context.getSystemService(
                android.companion.CompanionDeviceManager::class.java,
            ) ?: return
            @Suppress("DEPRECATION")
            manager.stopObservingDevicePresence(address)
        }
    }


    /** Opens or keeps the companion link. Safe to call repeatedly. */
    fun ensureCompanionLink() {
        scope.launch {
            val device = deviceRepository.devices.firstOrNull {
                it.isGarmin && stateStore.stayConnected(it.id)
            } ?: return@launch
            GarminLog.log("[GARMIN-COMPANION] holding the link to ${device.displayName}")
            forwarderFor(device.address, companion = true)?.ensureLink()
        }
    }

    /** Called when the stay-connected toggle changes. Off tears the companion link down. */
    fun onStayConnectedChanged(deviceId: String, enabled: Boolean) {
        stateStore.setStayConnected(deviceId, enabled)
        scope.launch {
            val address = deviceRepository.devices.firstOrNull { it.id == deviceId }?.address
            if (enabled) {
                address?.let(::observePresence)
                ensureCompanionLink()
            } else if (forwarderCompanion) {
                address?.let(::stopObservingPresence)
                GarminLog.log("[GARMIN-COMPANION] released; link no longer held")
                dropForwarder()
            }
        }
    }

    /**
     * Called when the music switch changes. The watch asks for the commands
     * once per link, so an open link is replaced for the change to show.
     */
    fun onMusicControlsChanged(deviceId: String, enabled: Boolean) {
        musicRelay.onEnabledChanged(deviceId, enabled)
        scope.launch {
            if (forwarder?.isLinkOpen != true) return@launch
            GarminLog.log("[GARMIN-MUSIC] music controls ${if (enabled) "on" else "off"}; reconnecting")
            val companion = forwarderCompanion
            dropForwarder()
            if (companion) ensureCompanionLink()
        }
    }

    /** Turns the watch's live streams on or off, now and for later links. */
    fun onLiveReadingsChanged(deviceId: String, enabled: Boolean) {
        stateStore.setLiveReadings(deviceId, enabled)
        scope.launch {
            if (!enabled) realtimeStore.clear()
            val current = forwarder ?: return@launch
            for (service in LIVE_SERVICES) {
                current.setRealtimeService(service, enabled)
            }
            GarminLog.log("[GARMIN-LIVE] live readings ${if (enabled) "on" else "off"}")
        }
    }

    /**
     * Holds the watch's live streams on for a recording another app runs, or lets them go.
     * The link is opened and held companion-style for the session, so the streams outlast
     * the idle timeout; letting go drops a link held only for the session.
     */
    fun holdLiveForSession(deviceId: String, held: Boolean) {
        scope.launch {
            val device = deviceRepository.devices.firstOrNull { it.id == deviceId && it.isGarmin } ?: return@launch
            if (held) {
                if (!sessionHolds.add(deviceId)) return@launch
                GarminLog.log("[GARMIN-LIVE] held for a recording session")
                val current = forwarderFor(device.address, companion = true) ?: return@launch
                current.ensureLink()
                for (service in LIVE_SERVICES) current.setRealtimeService(service, true)
            } else {
                if (!sessionHolds.remove(deviceId)) return@launch
                GarminLog.log("[GARMIN-LIVE] released by its recording session")
                if (stateStore.liveReadings(deviceId)) return@launch
                if (stateStore.stayConnected(deviceId)) {
                    forwarder?.let { current -> LIVE_SERVICES.forEach { current.setRealtimeService(it, false) } }
                } else {
                    dropForwarder()
                }
            }
        }
    }

    /** Android reports every associated device here, a bathroom scale included; only a watch is this bridge's. */
    override fun onCompanionDeviceAppeared(address: String) {
        if (deviceFor(address)?.isGarmin != true) return
        GarminLog.log("[GARMIN-COMPANION] $address is in range")
        ensureCompanionLink()
    }

    /**
     * The watch finished writing a recording: sync it now, in the background, through the
     * controller like every other sync, so it claims the radio, shows on the watch screen,
     * and cannot run beside a tapped or scheduled one. Busy is a no-op: that sync takes the
     * recording too.
     */
    private fun syncAnnouncedFile(address: String) {
        val device = deviceFor(address) ?: return
        val running = syncController.get().syncDevice(device.id, SyncTrigger.BACKGROUND)
        GarminLog.log(if (running == null) "[GARMIN-COMPANION] announced file; a sync already runs" else "[GARMIN-COMPANION] announced file; syncing now")
    }

    /** An app's display name, via the manifest `<queries>`. Null for an app it cannot see. */
    private fun appLabel(packageName: String): String? = try {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
    } catch (error: Throwable) {
        null
    }

    private fun toNotification(message: NotificationMsg): GarminNotification =
        GarminNotification(
            id = message.id,
            packageName = message.packageName,
            appLabel = message.appLabel,
            title = message.title ?: message.appLabel ?: message.packageName,
            subtitle = message.subtitle ?: "",
            body = message.body ?: "",
            category = categoryOf(message.categoryOrdinal),
            postedAt = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(message.whenEpochMillis),
                ZoneId.systemDefault(),
            ),
            actions = garminActionsFor(message),
        )

    /** An ordinal outside the enum means the capture side drifted; OTHER is the safe reading. */
    private fun categoryOf(ordinal: Int): GarminNotificationCategory =
        GarminNotificationCategory.entries.getOrElse(ordinal) {
            GarminNotificationCategory.OTHER
        }

    // Acting on a notification from the wrist.

    /**
     * Performs what the wearer chose. Dismiss is ours and maps onto the
     * listener's cancel; everything else is the app's own button, by index.
     * The phone side is every family's ([NotificationActions]).
     */
    private suspend fun performAction(request: GarminNotificationActionRequest) {
        val performed = if (request.action.isSynthetic) {
            notificationActions.dismiss(request.notificationId)
        } else {
            notificationActions.perform(
                request.notificationId,
                request.action.androidIndex,
                request.replyText,
            )
        }
        if (!performed) {
            // The notification is gone from the phone. Nothing to tell the watch.
            GarminLog.log(
                "[GARMIN-NOTIFY] \"${request.action.label}\" could not be " +
                    "performed on ${request.notificationId}",
            )
        } else if (!request.action.isSynthetic) {
            // GarminLog is silent in release builds.
            GarminLog.log("[GARMIN-NOTIFY] performed action ${request.action.androidIndex} on ${request.notificationId}")
        }
    }
}

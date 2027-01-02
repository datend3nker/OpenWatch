package tech.mmarca.openwatch.link

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openlink.OpenLinkDayFigures
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkEcgRecording
import tech.mmarca.openlink.OpenLinkElevationTiles
import tech.mmarca.openlink.OpenLinkFastingPlan
import tech.mmarca.openlink.OpenLinkLiveSubscription
import tech.mmarca.openlink.OpenLinkObservation
import tech.mmarca.openlink.OpenLinkObservationKey
import tech.mmarca.openlink.OpenLinkPlans
import tech.mmarca.openlink.OpenLinkSleepNights
import tech.mmarca.openlink.OpenLinkProfile
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingProgress
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkRunDynamics
import tech.mmarca.openlink.OpenLinkSettings
import tech.mmarca.openlink.host.OpenLinkCaller
import tech.mmarca.openlink.host.OpenLinkHostCapabilities
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncController

/** What OpenWatch offers over OpenLink. Every method returns at once; see [OpenLinkHostCapabilities]. */
@Singleton
class OpenWatchLinkCapabilities @Inject constructor(
    private val profileSync: LinkProfileSync,
    private val devices: LinkDevices,
    private val syncController: DeviceSyncController,
    private val sessions: LinkLiveSessions,
    private val settings: LinkSettingsStore,
    private val units: LinkSharedUnits,
    private val recorded: LinkRecordedWorkouts,
    private val elevation: LinkElevationTiles,
    private val runDynamics: LinkRunDynamics,
    private val ecgRecordings: LinkEcgRecordings,
    private val plans: LinkPlansStore,
    private val observations: LinkObservations,
    private val sleepNights: LinkSleepNightsStore,
    private val dayFigures: LinkDayFiguresStore,
    private val fasting: LinkFastingStore,
    private val healthReads: LinkHealthReads,
) : OpenLinkHostCapabilities {

    override fun profile(): OpenLinkProfile = profileSync.current()

    override fun setProfile(caller: OpenLinkCaller, profile: OpenLinkProfile) {
        profileSync.accept(profile)
    }

    override fun settings(): OpenLinkSettings = settings.linkSettings()

    /**
     * The store keeps the newer value per key and publishes what changed, which tells the other
     * clients; units it took make [caller] the app that decides them.
     */
    override fun setSettings(caller: OpenLinkCaller, settings: OpenLinkSettings) {
        this.settings.accept(settings)
        units.onSettingsFrom(caller.packageName, settings)
    }

    override fun elevationTiles(): OpenLinkElevationTiles = elevation.linkTiles()

    /** The tiles are copied off this thread; the publish of what is then held is the answer. */
    override fun setElevationTiles(caller: OpenLinkCaller, tiles: OpenLinkElevationTiles) =
        elevation.accept(caller.packageName, tiles)

    override fun devices(): List<OpenLinkDevice> = devices.devices.value

    override fun requestSync(caller: OpenLinkCaller, deviceId: String) {
        val device = devices.devices.value.firstOrNull { it.id == deviceId } ?: return
        // A scale, or any device whose family pulls nothing.
        if (!device.supportsSync) return
        // One sync at a time; a request while one runs is dropped, as a tap on the button would be.
        syncController.syncDevice(deviceId)
    }

    override fun startRecording(caller: OpenLinkCaller, request: OpenLinkRecordingRequest) =
        if (request.mode == OpenLinkRecordingMode.RECORD) recorded.start(request, caller.packageName) else sessions.startRecording(request)

    override fun stopRecording(caller: OpenLinkCaller, sessionId: String) =
        if (recorded.holds(sessionId)) recorded.stop(sessionId) else sessions.stopRecording(sessionId)

    /** The library hands on only the owner's, not repeated, not older than the last change. */
    override fun pauseRecording(caller: OpenLinkCaller, sessionId: String, atMillis: Long) = recorded.pause(sessionId)

    override fun resumeRecording(caller: OpenLinkCaller, sessionId: String, atMillis: Long) = recorded.resume(sessionId)

    override fun lapRecording(caller: OpenLinkCaller, sessionId: String) = recorded.lap(sessionId)

    /** The library hands on only the session owner's, from a version 6 client. */
    override fun recordingProgress(caller: OpenLinkCaller, progress: OpenLinkRecordingProgress) = sessions.progress(progress)

    /** A device's readings that come out of Health Connect go only to an app that may read them there itself. */
    override fun subscribeLive(caller: OpenLinkCaller, subscription: OpenLinkLiveSubscription) =
        sessions.subscribe(subscription, healthReads.of(caller))

    override fun unsubscribeLive(caller: OpenLinkCaller, sessionId: String) = sessions.unsubscribe(sessionId)

    /** The library keeps the runs after [sinceMillis], a page at a time. */
    override fun runDynamics(sinceMillis: Long): List<OpenLinkRunDynamics> = runDynamics.runs.value.orEmpty()

    /** The store keeps the caller's list; the next sync of a watch hands it on. */
    override fun setPlans(caller: OpenLinkCaller, plans: OpenLinkPlans) = this.plans.accept(caller.packageName, plans)

    override fun setSleepNights(caller: OpenLinkCaller, nights: OpenLinkSleepNights) = sleepNights.accept(caller.packageName, nights)

    /** The store keeps the caller's days; the next sync of a watch hands them on. */
    override fun setDayFigures(caller: OpenLinkCaller, figures: OpenLinkDayFigures) = dayFigures.accept(caller.packageName, figures)

    /** Kept here and handed to the watches, at once and with their next syncs. */
    override fun setFastingPlan(caller: OpenLinkCaller, plan: OpenLinkFastingPlan) = fasting.accept(caller.packageName, plan)

    override fun fastingEventsAcknowledged(caller: OpenLinkCaller, ids: List<String>) = fasting.acknowledged(caller.packageName, ids)

    override fun fastingEventsDropped(ids: List<String>) = fasting.dropped(ids)

    override fun ecgRecordings(sinceMillis: Long): List<OpenLinkEcgRecording> = ecgRecordings.current()

    override fun observationKeys(): List<OpenLinkObservationKey> = observations.keys()

    /** From memory; the library drops what is not offered, sorts and pages. */
    override fun observations(key: String?, sinceMillis: Long): List<OpenLinkObservation> = observations.observations(key, sinceMillis)
}

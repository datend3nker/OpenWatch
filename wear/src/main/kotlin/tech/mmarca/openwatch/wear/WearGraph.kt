package tech.mmarca.openwatch.wear

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import java.time.Year
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wear.sources.BedtimeSignal
import tech.mmarca.openwatch.wear.sources.DebugCapture
import tech.mmarca.openwatch.wear.sources.HeartRateSource
import tech.mmarca.openwatch.wear.sources.HrvWindowSource
import tech.mmarca.openwatch.wear.sources.SpotSource
import tech.mmarca.openwatch.wear.sources.VendorSources
import tech.mmarca.openwatch.wear.vendor.Vendors
import tech.mmarca.openwatch.wear.workout.ActivityDetectionMonitor
import tech.mmarca.openwatch.wear.workout.MetricStoreWorkoutRows
import tech.mmarca.openwatch.wear.workout.RecoveryAtStop
import tech.mmarca.openwatch.wear.workout.WorkoutPlans
import tech.mmarca.openwatch.wear.workout.RecoveryPlan
import tech.mmarca.openwatch.wear.workout.RemoteWorkout
import tech.mmarca.openwatch.wear.workout.WorkoutFigures
import tech.mmarca.openwatch.wear.workout.WorkoutGoal
import tech.mmarca.openwatch.wear.workout.WorkoutRecorder
import tech.mmarca.openwatch.wear.workout.WorkoutState
import tech.mmarca.openwatch.wear.workout.WorkoutStore
import tech.mmarca.openwatch.wearlink.Page
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions
import tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion
import tech.mmarca.openwatch.wearlink.WearLinkHardware
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * Everything the watch app runs on, built by hand once per process
 * ([OpenWatchWearApplication]): the store and the entry log over it, the
 * link's state and trust, the recorders and the sources they share, the link
 * server and the debug protocol. The watch has no DI framework; this file is its wiring, and
 * nothing else builds one of these parts.
 *
 * A part is built on first use, so a tile that only reads the store builds
 * nothing else. The recorders live as long as the process: [WearAppService]
 * starts, changes and stops them, and is the [host] they tell, on the main
 * thread, when they change what the plan rests on.
 */
internal class WearGraph(private val app: Application) {

    /** What the running service does when a part of the graph changes an input of its plan. Main thread. */
    interface Host {
        /** The sleep hold or the heart rate's source changed: the plan is decided again. */
        fun replan()

        /** [WornMonitor] says the heart rate should run, or rest off the wrist. */
        fun onWornChanged(wanted: Boolean)

        /** A workout started or ended: the foreground types and the plan follow. */
        fun onWorkoutChanged()

        /** The phone changed a setting: the recorders follow as for one changed on the watch. */
        fun onSettingsChanged()
    }

    /** The service while it runs; null otherwise, and then nothing is told. */
    @Volatile
    var host: Host? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun tellHost(action: Host.() -> Unit) {
        mainHandler.post { host?.action() }
    }

    /** True while the watch app is on screen: an input of the plan ([RecorderPlan.Inputs.interactive]). */
    @Volatile
    var interactive: Boolean = false
        private set

    /** `MainActivity` came to the front or left it: the running service plans again, so the steps come live or batched. */
    fun setInteractive(on: Boolean) {
        if (on == interactive) return
        interactive = on
        tellHost { replan() }
    }

    val debug: DebugProtocol by lazy { DebugProtocol.of(app) }
    val linkState = WearLinkState()
    val workoutState = WorkoutState()
    val secretKey = WearSecretKey()
    val phoneRequests: WearPhoneRequests by lazy { WearPhoneRequests(app) }
    val store: MetricStore by lazy { MetricStore(app) }

    /**
     * The entries made on the watch, by hand, on the quick log tile or by a
     * spot measurement: their one writer. A glass of water, wherever it was
     * logged, asks the quick log tile to show the day's new total.
     */
    val entries: EntryLog by lazy { EntryLog(store, onLogged = ::entryLogged) }

    /** The dashboard's tiles the wearer chose, in their order. The first read loads their file: off the main thread. */
    val tiles: WearTilePreferences by lazy { WearTilePreferences(app) }

    /** The quick log's entries the wearer chose, in their order. The first read loads their file: off the main thread. */
    val quickLog: WearQuickLogPreferences by lazy { WearQuickLogPreferences(app) }

    /** The settings as they change, on the watch or from the phone. The first read loads their file: off the main thread. */
    val settings: StateFlow<WatchPreferences>
        get() = settingsState.state

    // Held for the process: SharedPreferences keeps its change listener only weakly, so a
    // collected WearSettingsState would leave the flow at the value it had then.
    private val settingsState: WearSettingsState by lazy { WearSettingsState(app) }

    val trust: WearTrustStore by lazy {
        WearTrustStore(app, linkState, secretKey).also { it.onPending = { pending -> phoneRequests.notify(pending) } }
    }

    /**
     * The watch's sensors as it lists them, and how the batched recorders register on them:
     * one latency for all, and the variant each takes, decided from the list. Reads the sensor
     * list and the package manager.
     */
    private val sensorPort: SensorPort by lazy { AndroidSensorPort(app, debug) }
    val hardware: WatchHardware get() = sensorPort.hardware
    val batching: BatchingProfile by lazy { BatchingProfile.decide(hardware) }

    val wakeSync: SensorWakeSync by lazy { SensorWakeSync(app, debug, sensorPort) }

    /**
     * What the watch is built of and how the app listens to it now: for the phone's `GET_HW` and
     * the watch's own screen. Reads the package manager and a vendor's settings: not on the main thread.
     */
    fun hardwareReport(): WearLinkHardware.Report = SensorReport.report(app, hardware, batching, sensorPort.registrations, vendor.facts())

    /**
     * What the watch's vendor offers beyond the standard sensors, each part
     * behind a contract of `sources`: another source of the heart rate, the
     * HRV windows' sources, SpO2, skin temperature, the bedtime switch. The
     * recorders and the screens see only the contracts; `vendor/Vendors.kt`
     * is the one place that names a vendor. Reads the sensor list and the
     * package manager.
     */
    val vendor: VendorSources by lazy { Vendors.sources(app, debug) }

    private val sensorHeartRate: HeartRateSource by lazy { SensorHeartRateSource(app, debug, sensorPort, batching) }

    /** The night's HRV windows and a spot HRV take turns with the sensor: one window at a time. */
    private val hrvClaim = SensorClaim()

    /** The night's SpO2 and a spot one take turns with their source's tracker, which serves the first reader only. */
    private val spo2Claim = SensorClaim()

    /** The vendor's own bedtime switch; without one, or where it answers nothing, Do Not Disturb stands in. */
    val bedtimeSignal: BedtimeSignal? get() = vendor.bedtime

    val heartRate: HeartRateRecorder by lazy {
        HeartRateRecorder(
            store,
            sensor = sensorHeartRate,
            alternatives = vendor.heartRate,
            debug = debug,
            onSourceChanged = { tellHost { replan() } },
            onSample = { at, bpm ->
                sleepMinutes.noteHeartRate(at, bpm)
                if (workout.isActive || workout.isRecovering) workout.noteHeartRate(at, bpm)
                pruneKeptSeries(at)
            },
            onContact = { at, contact -> sleepMinutes.noteHeartRateContact(at, contact) },
            // Whichever source delivers, its batch is the wake-up every other sensor's buffer is emptied in.
            onWake = { wakeSync.onWake() },
            // Plugged in, as the sleep minutes judge it: a full battery on the charger no longer charges.
            onCharger = {
                (app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            },
        )
    }

    val sleepMinutes: SleepMinuteRecorder by lazy {
        SleepMinuteRecorder(
            app,
            store,
            linkState,
            debug,
            sensorPort,
            batching,
            isHeartRateRecording = { heartRate.isDense },
            stepsInMinute = ::stepsInMinute,
            // The heart rate runs at full rate while sleep is held; the plan reads it.
            onSleepHoldChange = { holding, quietRunStart ->
                skinTemperature.onHoldChange(holding, System.currentTimeMillis(), quietRunStart)
                tellHost { replan() }
            },
            wakeSync = wakeSync,
            // A synced hold rests on the heart rate's batches waking the watch: only a waking sensor's do.
            syncedHold = { heartRate.isDense && batching.heartRate?.wakeUp == true && WearSettings.syncedSleepHold(app) },
            onSyncedHoldFailed = { WearSettings.noteSyncedHoldFailed(app) },
            flushHeartRate = { heartRate.flushSensor() },
            // A long difference of the step counter waits for these minutes' movement.
            onMinutesStored = { steps.noteMovementStored(it) },
            bedtimeSignal = bedtimeSignal,
            motion = vendor.motion,
        )
    }

    val steps: StepRecorder by lazy {
        StepRecorder(app, store, debug, sensorPort, batching, wakeSync, heartRateDense = { heartRate.isDense }, movementRecorded = { sleepMinutes.isRunning })
    }
    val ascent: AscentRecorder by lazy { AscentRecorder(app, store, debug, sensorPort, batching, wakeSync) }

    val nightHrv: NightHrvRecorder by lazy {
        NightHrvRecorder(
            app,
            store,
            debug,
            isHolding = { linkState.state.value.sleepHoldActive },
            sources = NightHrvSources(vendor.hrv.map { HrvChoice(it.id, it.name, it.night, it.isPermitted) }),
            claim = hrvClaim,
            spo2Busy = { spo2Claim.holder != null },
        )
    }

    /** The pulse-wave log: short raw PPG windows at rest by day, their features kept for a later study ([PulseWaveRecorder]). */
    val pulseWave: PulseWaveRecorder by lazy {
        PulseWaveRecorder(
            app,
            store,
            debug,
            source = vendor.pulseWave,
            heartRate = { liveHeartRate.takeIf { sensors.heartRate }?.let { live -> SpotSensor(live::listen) } },
            motion = { spotMotion },
            claim = hrvClaim,
            busy = { linkState.state.value.sleepHoldActive || spo2Claim.holder != null },
        )
    }

    val daytimeHrv: DaytimeHrvRecorder by lazy {
        DaytimeHrvRecorder(
            app,
            store,
            debug,
            windows = ::spotHrvWindow,
            heartRate = { liveHeartRate.takeIf { sensors.heartRate }?.let { live -> SpotSensor(live::listen) } },
            motion = { spotMotion },
            claim = hrvClaim,
            isHolding = { linkState.state.value.sleepHoldActive },
            workoutActive = { workout.isActive || workout.isRecovering },
            spo2Busy = { spo2Claim.holder != null },
        )
    }

    val skinTemperature: SkinTemperatureRecorder by lazy {
        // A source that reports only a change says how long its last reading stands. Whether it
        // records all day, the plan says (RecorderPlan.Plan.skinAllDay).
        SkinTemperatureRecorder(
            store,
            vendor.skin?.source ?: SpotSource.absent(),
            debug,
            holdLastMillis = vendor.skin?.holdLastMillis ?: 0L,
            wakeSync = wakeSync,
        )
    }

    /** Whether the watch's skin source can record all day on the wrist ([tech.mmarca.openwatch.wear.sources.SkinSource.allDay]); the wearer chooses. */
    val skinAllDay: Boolean get() = vendor.skin?.allDay == true

    val spo2: Spo2Recorder by lazy {
        Spo2Recorder(app, store, vendor.nightSpo2 ?: SpotSource.absent(), debug, isHolding = { linkState.state.value.sleepHoldActive }, claim = spo2Claim, hrvBusy = { hrvClaim.holder != null })
    }

    /**
     * Every recorder, in the order a plan is applied: the heart rate first,
     * because the step counter's variant follows the heart rate in force.
     */
    val recorders: List<Recorder> by lazy { listOf(heartRate, steps, sleepMinutes, ascent, nightHrv, pulseWave, daytimeHrv, skinTemperature, spo2) }

    val worn: WornMonitor by lazy {
        WornMonitor(
            app,
            debug,
            onWorn = { at, worn -> sleepMinutes.noteWorn(at, worn) },
            onHeartRateWanted = { wanted -> tellHost { onWornChanged(wanted) } },
        )
    }

    /** Its callback already runs on the main thread. */
    val workout: WorkoutRecorder by lazy {
        WorkoutRecorder(app, store, workoutState, debug, settings = { settings.value }, sweatLossSource = vendor.sweatLoss) {
            host?.onWorkoutChanged()
        }
    }

    /** The offer of a walk or a run seen in the step minutes, while no workout or recovery runs. The service starts it. */
    val detection: ActivityDetectionMonitor by lazy {
        ActivityDetectionMonitor(app, store, debug, settings = { settings.value }, workoutRunning = { workout.isActive || workout.isRecovering }, runningStartMillis = { workoutState.state.value.startMillis })
    }

    /** The reminder to move after sitting by day. The service starts it. */
    val moveReminder: MoveReminderMonitor by lazy {
        MoveReminderMonitor(
            app, store, debug, settings = { settings.value },
            sleepHolding = { linkState.state.value.sleepHoldActive },
            workoutRunning = { workout.isActive || workout.isRecovering },
            stepsRecorded = { steps.isRunning },
            screenTaken = { phoneNotifications.isCallRinging || spot.isRunning },
        )
    }

    /** What the watch's alarm clock shows, kept for the phone's sleep inputs. The service starts it. */
    val alarmSampler: WatchAlarmSampler by lazy { WatchAlarmSampler(app, store) }

    /** The morning's question for the night's rating. The service starts it. */
    /** The phone's request to take the cuff comparison's pulse-wave window ([WearLinkBpCalibration]): a notification that opens the measurement. */
    private val bpCalibrationPrompt: BpCalibrationPrompt by lazy { BpCalibrationPrompt(app, appVisible = { interactive }, measuring = { hrvClaim.holder != null || spo2Claim.holder != null }) }

    val sleepRatingPrompt: SleepRatingPromptMonitor by lazy {
        SleepRatingPromptMonitor(
            app, store, debug, settings = { settings.value },
            sleepHolding = { linkState.state.value.sleepHoldActive },
            workoutRunning = { workout.isActive || workout.isRecovering },
            screenTaken = { phoneNotifications.isCallRinging || spot.isRunning },
            logEntry = { entries.log(it.type, it.value, it.second, atMillis = it.epochMillis) },
        )
    }

    /** A vendor's research capture of a raw signal, for debuggable builds; null on a watch without one. */
    val debugCapture: DebugCapture? get() = vendor.debugCapture

    /** The heart rate as it happens: the phone's `HR_LIVE` windows. */
    val liveHeartRate: LiveHeartRate by lazy { LiveHeartRate(app, isRecording = { heartRate.isRunning }) }

    /**
     * What the watch has to measure with, read once: the facts the recorders,
     * the link and the spot measurements go by (the heart rate, the
     * heart-beat sensor, the step counter, the barometer) and the GPS
     * receiver. The screens offer a metric, a workout's field or a spot
     * measurement by it. Reads the sensor list and the package manager: not
     * on the main thread.
     */
    val sensors: WatchSensors by lazy {
        WatchSensors(
            heartRate = liveHeartRate.hasSensor,
            heartBeat = HeartBeatSensor.hasSensor(app),
            rawPpg = defaultHrv?.night?.isAvailable == true,
            stepCounter = StepRecorder.hasStepCounter(app),
            barometer = AscentRecorder.hasBarometer(app),
            gps = app.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS),
            spo2 = vendor.spotSpo2?.isAvailable == true,
            skinAllDay = skinAllDay,
            pulseWave = pulseWave.hasSensor,
        )
    }

    /** The HRV windows' default source, the one the wearer has when nothing else is chosen. */
    private val defaultHrv get() = vendor.hrv.firstOrNull { it.id == MeasurementSource.RAW_SENSOR }

    /** The spot measurements the vendor's platform last listed (an ECG, a body composition): empty until the measure list has asked once. */
    val listedSpots: StateFlow<Set<SpotKind>> get() = vendor.platformSpots?.listed ?: noSpots

    private val noSpots = MutableStateFlow(emptySet<SpotKind>())

    /** [sensors] with the ECG and body composition the platform lists in [listed]. */
    fun withListedSpots(sensors: WatchSensors, listed: Set<SpotKind>): WatchSensors =
        sensors.copy(ecg = SpotKind.ECG in listed, bodyComposition = SpotKind.BODY_COMPOSITION in listed)

    /**
     * Asks the vendor's platform again which spot measurements it has, without waiting, when the
     * wearer opens the measure list: not at the start of the service, so a wearer who never looks
     * at the list never has the platform bound for it. The answer reaches [listedSpots].
     */
    fun refreshListedSpots() {
        vendor.platformSpots?.refresh()
    }

    /** The grant the platform's spot measurements read under; null on a watch without them. */
    val platformSpotsPermission: String? get() = vendor.platformSpots?.permission

    private val heartBeats: HeartBeatSensor by lazy { HeartBeatSensor(app) }
    private val spotPressure: PressureSensor by lazy { PressureSensor(app) }
    private val spotMotion: MotionSensor by lazy { MotionSensor(app) }

    /**
     * The window a spot HRV takes its beats from, chosen when it starts: the source the wearer
     * chose for the HRV where the watch has it for a spot, else the single beats where the watch
     * reports them, else the default source; null with none.
     */
    private fun spotHrvWindow(): HrvWindowSource? {
        val wanted = WearSettings.hrvSource(app)
        val chosen = vendor.hrv.firstOrNull { it.id == wanted && it.id != MeasurementSource.RAW_SENSOR }?.spot?.takeIf { it.isAvailable }
        return when {
            chosen != null -> chosen
            sensors.heartBeat -> HeartBeatWindowSource(heartBeats)
            else -> defaultHrv?.spot?.takeIf { it.isAvailable }
        }
    }

    /**
     * The spot measurements the wearer starts by hand, each over a source of
     * its own and only where [sensors] has its sensor (read when one starts,
     * off the main thread): the screens run them through it and never open a
     * sensor.
     */
    val spot: SpotMeasurements by lazy {
        SpotMeasurements(
            app,
            heartRate = { liveHeartRate.takeIf { sensors.heartRate }?.let { live -> SpotSensor(live::listen) } },
            hrvWindows = ::spotHrvWindow,
            motion = { spotMotion },
            hrvClaim = hrvClaim,
            pressure = { spotPressure.takeIf { sensors.barometer } },
            spo2 = { vendor.spotSpo2?.takeIf { sensors.spo2 } },
            spo2Claim = spo2Claim,
            spo2Granted = { WearPermissions.hasOxygenSaturation(app) },
            ecg = { vendor.platformSpots?.takeIf { SpotKind.ECG in it.listed.value }?.ecg() },
            bodyComposition = { profile ->
                vendor.platformSpots?.takeIf { SpotKind.BODY_COMPOSITION in it.listed.value }?.bodyComposition(profile)
            },
            profile = { settings.value.bodyProfile().takeIf { vendor.platformSpots?.takes(it) == true } },
            phoneTakesBodyComposition = { store.state(WearLinkServerHost.PHONE_BODY_COMPOSITION_STATE) != "0" },
            additionalGranted = { platformSpotsPermission?.let { WearPermissions.isGranted(app, it) } == true },
            heartRateGranted = { WearPermissions.hasHeartRate(app) },
            pulseWaveSpot = PulseWaveSpot(
                source = { vendor.pulseWave },
                heartRate = { liveHeartRate.takeIf { sensors.heartRate }?.let { live -> SpotSensor(live::listen) } },
                motion = { spotMotion },
                claim = hrvClaim,
                busy = { linkState.state.value.sleepHoldActive || spo2Claim.holder != null },
                keep = { row -> store.put(WearMetrics.PULSE_WAVE, row).also { if (it) store.prune(WearMetrics.PULSE_WAVE, System.currentTimeMillis()) } },
                debug = debug,
            ),
            entries = entries,
            keepEcg = { recording, chunks ->
                val kept = store.putAll(WearMetrics.ECG_TRACE, chunks) && store.put(WearMetrics.ECG, recording)
                // Kept a month, as the policy says: a write is when the old ones go.
                if (kept) System.currentTimeMillis().let { now -> store.prune(WearMetrics.ECG, now); store.prune(WearMetrics.ECG_TRACE, now) }
                kept
            },
            debug = debug,
        )
    }

    @Volatile
    private var keptSeriesPrunedAt = 0L

    /**
     * An ECG and a run's dynamics are pruned when the next one is written. Once a day, on the heart
     * rate's clock, they are pruned as well, so one recorded once is not kept past its month for want
     * of a next, as the policy says.
     */
    private fun pruneKeptSeries(at: Long) {
        if (at - keptSeriesPrunedAt < SyncRetention.DAY_MILLIS) return
        keptSeriesPrunedAt = at
        for (metric in listOf(WearMetrics.ECG, WearMetrics.ECG_TRACE, WearMetrics.RUN_DYNAMICS, WearMetrics.PULSE_WAVE)) store.prune(metric, at)
    }

    /** The phone's figures for the last days (`PUT_DAY`): the night, the resting heart rate, energy and distance. The first read loads their file. */
    /** Four weeks of cardio load, the watch's own and the phone's. */
    val cardioLoads: CardioLoadHistory by lazy { CardioLoadHistory(app) }

    val phoneDays: PhoneDays by lazy { PhoneDays(app) }

    /** When a phone last pulled, and the reminder to sync before unpulled rows are pruned. */
    val pulls: PhonePulls by lazy { PhonePulls(app) }
    val syncReminder: SyncReminder by lazy {
        SyncReminder(app, pulls, firstTrustedMillis = { linkState.state.value.trusted.minOfOrNull { it.trustedAtMillis } })
    }

    /** The phone's notifications, shown on the watch as they come over the link; memory only. */
    val phoneNotifications: PhoneNotifications by lazy { PhoneNotifications(app, count = { debug.count(it) }) }

    /** How the wrist's actions reach a phone: Bluetooth, which builds nothing until a send; a test puts its own in. */
    @Volatile
    var phoneDialer: PhoneDialer = BluetoothPhoneDialer({ app.getSystemService(BluetoothManager::class.java)?.adapter }, ::localName)

    /** Carries the wearer's actions on the phone's notifications back to the phone that sent each. */
    val wristSender: PhoneWristSender by lazy {
        PhoneWristSender(tokenFor = trust::tokenFor, dialer = { phoneDialer }, notifications = phoneNotifications, count = { debug.count(it) })
    }

    /** The fasting timer: the phone's plan and what the wearer did with it. */
    val fasting: FastingStore by lazy { FastingStore(FastingStore.preferences(app), onChanged = { fastingReminders.arm() }) }

    val fastingReminders: FastingReminders by lazy { FastingReminders(app, state = { fasting.state.value }) }

    /** The workout plans the phone gave the watch, which the goal screen offers. */
    val workoutPlans: WorkoutPlans by lazy { WorkoutPlans.of(app) }

    val link: WearLinkServerHost by lazy {
        WearLinkServerHost(
            adapter = { app.getSystemService(BluetoothManager::class.java)?.adapter },
            trust = trust,
            store = store,
            live = liveHeartRate,
            hrvAvailable = { nightHrv.hasSensor },
            skinAvailable = { vendor.skin?.source?.isAvailable == true },
            spo2Available = { vendor.spotSpo2?.isAvailable == true },
            // The platform lists its ECG once the measure list has asked; a kept one is sent either way.
            ecgAvailable = { SpotKind.ECG in listedSpots.value || store.count(WearMetrics.ECG) > 0 },
            onPhoneActive = { at -> sleepMinutes.notePhoneActive(at) },
            heldPreferences = { WearPreferenceCodec.encode(WearSettings.read(app), abilities()) },
            setPreference = ::applyPhonePreference,
            workouts = ::workoutsPulled,
            putDay = { day ->
                day.cardioLoad?.let { cardioLoads.phone(day.epochDay, it) }
                phoneDays.put(day).also {
                    // The skin variation comes with the day: its tile shows it now, not at its next refresh.
                    if (day.skinDelta100 != null || day.skinNightsNeeded != null) {
                        TileService.getUpdater(app).requestUpdate(SkinTemperatureTileService::class.java)
                        // The complication too, or the face shows yesterday's figure until its hourly ask.
                        ComplicationDataSourceUpdateRequester.create(app, ComponentName(app, SkinTemperatureComplicationService::class.java))
                            .requestUpdateAll()
                    }
                }
            },
            putPlan = workoutPlans::apply,
            fasting = { peer, request -> fasting.request(peer, request) },
            notifications = phoneNotifications,
            workoutControl = remoteWorkout::control,
            workoutLive = remoteWorkout::live,
            workoutShadow = remoteWorkout::takeShadow,
            hasGps = { sensors.gps },
            localName = ::localName,
            state = linkState,
            hardwareReport = ::hardwareReport,
            describedSettings = {
                PhoneSettings.describe(
                    app,
                    WearSettings.read(app),
                    abilities(),
                    vendor.choices,
                    skinAvailable = vendor.skin?.source?.isAvailable == true,
                    skinAllDay = skinAllDay,
                    spo2Available = vendor.spotSpo2?.isAvailable == true,
                    sweatLossListed = vendor.sweatLoss?.isListed == true,
                    platformMotionAvailable = vendor.motion != null,
                    rawMotionAvailable = debug.isEnabled,
                    pulseWaveAvailable = pulseWave.hasSensor,
                )
            },
        )
    }

    /**
     * The workout an app on the phone has the watch record (OpenLink's `RECORD`): the ordinary
     * workout, steered with the workout screen's own commands, its session kept in the store.
     */
    private val remoteWorkout: RemoteWorkout by lazy {
        RemoteWorkout(
            RemoteWorkout.Stored(store),
            object : RemoteWorkout.Controls {
                // A route only where the watch has a receiver, as a start on the wrist decides it.
                // The phone was told of GPS and waits for the route: no saving mode for its starts.
                override fun start(sport: WorkoutSport, goal: WorkoutGoal) =
                    WearAppService.startWorkout(app, sport, gps = sport.gps && sensors.gps, goal = goal, gpsSaver = false)
                override fun pause() = WearAppService.pauseWorkout(app)
                override fun resume() = WearAppService.resumeWorkout(app)
                override fun lap() = WearAppService.lapWorkout(app)
                // Straight to the recorder: the service already runs for the workout.
                override fun phoneFixes(workoutStartMillis: Long, fixes: List<WearLinkWorkoutControl.PhoneFix>) =
                    workout.phoneFixes(workoutStartMillis, fixes)
                // The recovery as the workout screen chooses it; a live one is measured without asking, as no one
                // may be at the watch to answer, and reaches the app with the summary's second ask.
                override fun stop() = WearAppService.stopWorkout(
                    app,
                    workoutState.state.value.snapshot
                        ?.let { RecoveryPlan.atStop(it.rest, it.heartRateBpm, settings.value.zoneBasis()) }
                        ?: RecoveryAtStop.NONE,
                )
            },
            workoutState.state,
            summaryOf = { remoteWorkoutSummary(it) },
            zoneBounds = { settings.value.zoneBasis()?.boundsBpm.orEmpty() },
            zoneBoundsFor = { StartProfileZones.bounds(settings.value, it) },
            summaryFor = { start, profile -> remoteWorkoutSummary(start, profile) },
        )
    }

    /**
     * A recorded workout's summary for the app, from the figures the watch's own summary shows
     * ([WorkoutFigures]): the time in each zone and the zones' bounds, the TRIMP, and the recovery
     * once the two minutes after the stop are worked out. Link thread.
     */
    private fun remoteWorkoutSummary(workoutStartMillis: Long, profile: WearLinkStartProfile? = null): WearLinkWorkoutControl.Summary? {
        val figures = WorkoutFigures(store, { settings.value }).of(workoutStartMillis, profile) ?: return null
        val state = workoutState.state.value
        val recovery = state.recovery?.falls?.takeIf { state.startMillis == workoutStartMillis }
        return WearLinkWorkoutControl.Summary(
            zoneSeconds = figures.zoneSeconds.map { it.toInt() },
            zoneLowerBoundsBpm = StartProfileZones.bounds(settings.value, profile).takeIf { figures.zoneSeconds.isNotEmpty() }.orEmpty(),
            trimp = figures.trimp,
            recovery1MinBpm = recovery?.oneMinuteBpm,
            recovery2MinBpm = recovery?.twoMinutesBpm,
        )
    }

    private val workoutStore by lazy { WorkoutStore(MetricStoreWorkoutRows(store)) }

    /**
     * The workouts a phone pulls (`WO_SINCE`), the last series of its sync:
     * the pull is recorded here, for the status screen and the reminder to
     * sync. A workout whose sweat loss is still awaited waits for it. Link thread.
     */
    private fun workoutsPulled(sinceEpochMillis: Long, limit: Int): Page<WearLinkWorkout> =
        workoutStore.workoutsSince(sinceEpochMillis, limit, workout.syncHeldFrom(System.currentTimeMillis())).also { syncReminder.onPulled(System.currentTimeMillis()) }

    /** What the watch can offer the phone's settings screen, which the phone cannot change. */
    fun abilities() = WatchAbilities(
        // What a wearer could choose now: an HRV source behind a grant of its own only once the grant is in.
        offered = vendor.heartRate.filterValues { it.isAvailable }.keys +
            vendor.hrv.filter { it.night.isAvailable && it.isPermitted() }.map { it.id },
        skin = vendor.skin != null,
        spo2 = vendor.nightSpo2 != null,
        // A sensor of the watch itself: a platform's tracker is not the skin_sensor the phone asks about.
        skinSensor = vendor.skin?.isWatchSensor == true,
        skinAllDay = skinAllDay,
        skinGranted = WearPermissions.hasSkinTemperature(app),
        spo2Granted = WearPermissions.hasOxygenSaturation(app),
    )

    /** A setting the phone changed: stored, and the running service follows. Link thread. */
    private fun applyPhonePreference(key: String, value: String): Boolean {
        // The phone's open nap questions: a list to ask from, not a setting (WearLinkNapQuestions).
        if (key == WearLinkNapQuestions.KEY) return sleepRatingPrompt.napQuestions.set(value)
        // The days the phone has an answer to the wake-up question for (WearLinkWokeQuestion).
        if (key == WearLinkWokeQuestion.KEY) return sleepRatingPrompt.wokeQuestion.setAnswered(value)
        // The phone's request for a cuff comparison's pulse-wave window: asked, never started (WearLinkBpCalibration).
        if (key == WearLinkBpCalibration.KEY) return bpCalibrationPrompt.request(value, pulseWave.hasSensor, workout.isActive || workout.isRecovering)
        var before: WatchPreferences? = null
        var accepted = false
        val after = WearSettings.update(app) { current ->
            before = current
            WearPreferenceCodec.apply(current, abilities(), key, value)?.also { accepted = true } ?: current
        }
        val held = before
        if (!accepted || held == null) return false
        // The phone sends its shared settings, the goals, with every sync: one that changes nothing resets nothing.
        if (after == held) return true
        if (after.stepGoal != held.stepGoal) {
            ComplicationDataSourceUpdateRequester.create(app, ComponentName(app, StepsComplicationService::class.java)).requestUpdateAll()
        }
        if (after.waterGoalMl != held.waterGoalMl) TileService.getUpdater(app).requestUpdate(QuickLogTileService::class.java)
        tellHost { onSettingsChanged() }
        return true
    }

    /** An entry was written: the quick log tile's ring follows the water. Any thread. */
    private fun entryLogged(type: WearLinkEntry.Type) {
        if (type == WearLinkEntry.Type.WATER) TileService.getUpdater(app).requestUpdate(QuickLogTileService::class.java)
        // Rated, from the prompt or the quick log: the morning's question is answered.
        if (type == WearLinkEntry.Type.SLEEP_RATING) app.getSystemService(NotificationManager::class.java)?.cancel(SleepRatingPromptMonitor.NOTIFICATION_ID)
    }

    /** The steps stored for the minute that starts at [minuteStartMillis]. Any thread. */
    private fun stepsInMinute(minuteStartMillis: Long): Int =
        store.since(WearMetrics.STEPS, minuteStartMillis - 1, 2)
            .filter { it.epochMillis == minuteStartMillis }.sumOf { it.steps }

    /** The watch's Bluetooth name, as the phone will show it. */
    @SuppressLint("MissingPermission")
    private fun localName(): String {
        // The service only runs with the Bluetooth grant (startIfPermitted); the catch covers a revocation since.
        if (!WearPermissions.hasBluetooth(app)) return Build.MODEL
        return runCatching { app.getSystemService(BluetoothManager::class.java)?.adapter?.name }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }
}

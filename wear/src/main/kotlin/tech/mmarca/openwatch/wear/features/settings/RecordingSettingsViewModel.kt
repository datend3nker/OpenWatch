package tech.mmarca.openwatch.wear.features.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.wear.MoveHours
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearAppService
import tech.mmarca.openwatch.wear.WearGraph
import tech.mmarca.openwatch.wear.WearSettings
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.sources.SourceChoices
import tech.mmarca.openwatch.wear.wearGraph
import tech.mmarca.openwatch.wearlink.HeartRateInterval

/** What the recording settings read and change, apart from the screen: the watch's settings file ([GraphRecordingSettingsPort]), a fake in a test. */
internal interface RecordingSettingsPort {
    /** The sources a wearer chooses between, where the watch's vendor offers more than the sensor; null elsewhere. Blocks. */
    fun choices(): SourceChoices?

    /** Whether the watch has a source of the night's skin temperature: a sensor of its own or a vendor's platform. Blocks. */
    fun skin(): Boolean

    /** Whether that source can record all day on the wrist, not only asleep: the all-day switch is offered. Blocks. */
    fun skinAllDay(): Boolean = false

    /** Whether the watch has a source of the night's SpO2. Blocks. */
    fun spo2(): Boolean

    /** Whether the watch lists a sweat loss estimate for runs and walks. Blocks: it reads a file. */
    fun sweatLoss(): Boolean
    /** Whether a workout's raw motion can be kept: a debuggable build, the only one whose files adb reads. */
    fun rawMotion(): Boolean

    /** Whether the watch has the raw PPG the pulse-wave log reads. */
    fun pulseWave(): Boolean = false

    /** Whether the watch's vendor collects the wrist's movement itself. */
    fun motion(): Boolean = false

    /** Applies [change] to the stored settings and tells the running service. Blocks. */
    fun change(change: (WatchPreferences) -> WatchPreferences)
}

/**
 * The recording settings screen's state; null parts are not read yet. The choices are the
 * sources the watch's vendor offers beside the sensor, empty on a watch with none, each list
 * in the order its setting steps through. [refusedNote] is there while the vendor's platform
 * last refused this app: what happened, and the way out on this watch.
 */
internal data class RecordingSettingsUiState(
    val settings: WatchPreferences? = null,
    val heartRateChoices: List<SourceChoice> = emptyList(),
    val hrvChoices: List<SourceChoice> = emptyList(),
    @StringRes val sourcesNote: Int? = null,
    @StringRes val refusedNote: Int? = null,
    val skin: Boolean = false,
    val skinAllDay: Boolean = false,
    val spo2: Boolean = false,
    val sweatLoss: Boolean = false,
    val rawMotion: Boolean = false,
    /** The watch's vendor collects the wrist's movement itself: the switch for the sleep minutes to read it. */
    val motion: Boolean = false,
    /** The watch has the raw PPG: the switch for the pulse-wave log. */
    val pulseWave: Boolean = false,
    /** Until when the move reminder is paused, epoch millis; 0 for not paused. */
    val movePausedUntil: Long = 0L,
)

/**
 * The recording settings' state: the settings as they change, on the watch
 * or from the phone's `SET_PREF`, the sources the watch's vendor offers and
 * whether its platform last refused this app, all read off the main thread;
 * each change goes to the [port] off the main thread too.
 */
internal class RecordingSettingsViewModel(
    private val port: RecordingSettingsPort,
    settings: Flow<WatchPreferences>,
    private val io: CoroutineDispatcher,
    scope: CoroutineScope,
    /** Until when the move reminder is paused ([WearSettings.moveReminderPause]). */
    movePause: Flow<Long> = flowOf(0L),
) : ViewModel(scope) {

    /** What the watch offers, read once, and the refusal as it changes: its first value loads a file. */
    private val offered: Flow<Offered> = flow {
        val choices = port.choices()
        val offered = Offered(choices, port.skin(), port.skinAllDay(), port.spo2(), port.sweatLoss(), port.rawMotion(), port.motion(), refused = false, pulseWave = port.pulseWave())
        emit(offered)
        choices?.refused?.collect { emit(offered.copy(refused = it)) }
    }.flowOn(io)

    private data class Offered(
        val choices: SourceChoices?,
        val skin: Boolean,
        val skinAllDay: Boolean,
        val spo2: Boolean,
        val sweatLoss: Boolean,
        val rawMotion: Boolean,
        val motion: Boolean,
        val refused: Boolean,
        val pulseWave: Boolean = false,
    )

    val state: StateFlow<RecordingSettingsUiState> =
        combine(settings.flowOn(io), offered.onStart { emit(Offered(null, skin = false, skinAllDay = false, spo2 = false, sweatLoss = false, rawMotion = false, motion = false, refused = false)) }, movePause.flowOn(io)) { prefs, offered, movePausedUntil ->
            RecordingSettingsUiState(
                settings = prefs,
                heartRateChoices = offered.choices?.heartRate.orEmpty(),
                hrvChoices = offered.choices?.hrv.orEmpty(),
                sourcesNote = offered.choices?.note,
                refusedNote = offered.choices?.refusedNote?.takeIf { offered.refused },
                skin = offered.skin,
                skinAllDay = offered.skinAllDay,
                spo2 = offered.spo2,
                sweatLoss = offered.sweatLoss,
                rawMotion = offered.rawMotion,
                motion = offered.motion,
                pulseWave = offered.pulseWave,
                movePausedUntil = movePausedUntil,
            )
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), RecordingSettingsUiState())

    fun setHeartRatePowerSave(on: Boolean) = change {
        it.copy(heartRateDay = if (on) HeartRateInterval.POWER_SAVE else HeartRateInterval.EVERY_10_SECONDS)
    }

    fun setSyncedSleepHold(synced: Boolean) = change { it.copy(syncedSleepHold = synced) }

    fun setHeartRateSource(source: WearSettings.Source) = change { it.copy(heartRateSource = source) }

    fun setHrvSource(source: WearSettings.Source) = change { it.copy(hrvSource = source) }

    /** Skin temperature at night; switching on needs the grant the screen asked for. */
    fun setSkinTemperature(on: Boolean) = change { it.copy(skinTemperature = on) }

    /** Skin temperature all day as well as asleep; it rests on the skin switch and its grant. */
    fun setSkinAllDay(on: Boolean) = change { it.copy(skinAllDay = on) }

    /** SpO2 at night; switching on needs the grant the screen asked for. */
    fun setSpo2AtNight(on: Boolean) = change { it.copy(spo2AtNight = on) }

    /** Whether a run or a ride with a route pauses by itself; a workout that runs keeps what it started with. */
    fun setAutoPause(on: Boolean) = change { it.copy(autoPause = on) }

    /** Whether the watch offers to record a walk or a run it sees in the step minutes. */
    fun setAutoDetect(on: Boolean) = change { it.copy(autoDetect = on) }

    fun setNightHrv(on: Boolean) = change { it.copy(nightHrv = on) }

    fun setPulseWaveLog(on: Boolean) = change { it.copy(pulseWaveLog = on) }
    fun setDaytimeHrv(on: Boolean) = change { it.copy(daytimeHrv = on) }
    fun setRecordMotion(on: Boolean) = change { it.copy(recordMotion = on) }
    fun setRunningDynamics(on: Boolean) = change { it.copy(runningDynamics = on) }

    fun setPoolLength(metres: Int) = change { it.copy(poolLengthMetres = metres) }

    fun setAutoStartWorkout(on: Boolean) = change { it.copy(autoStartWorkout = on) }

    fun setMoveReminder(on: Boolean) = change { it.copy(moveReminder = on) }

    /** Edits the hours the move reminder may come in, against what is held, so two quick taps both count. */
    fun changeMoveHours(edit: (MoveHours) -> MoveHours) = change { it.copy(moveHours = edit(it.moveHours)) }

    fun setGpsSaver(on: Boolean) = change { it.copy(gpsSaver = on) }
    fun setSleepRatingPrompt(on: Boolean) = change { it.copy(sleepRatingPrompt = on) }

    /** Whether a run or a walk asks the watch for its sweat loss; a workout that runs keeps what it started with. */
    fun setSweatLoss(on: Boolean) = change { it.copy(sweatLoss = on) }

    /** Whether the sleep minutes read the vendor's movement where the wearer chose its platform. */
    fun setPlatformMotion(on: Boolean) = change { it.copy(platformMotion = on) }

    private fun change(edit: (WatchPreferences) -> WatchPreferences) {
        viewModelScope.launch(io) { port.change(edit) }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** The screen's ViewModel over the process's graph. */
        fun create(context: Context): RecordingSettingsViewModel {
            val app = context.applicationContext
            val graph = app.wearGraph
            return RecordingSettingsViewModel(
                port = GraphRecordingSettingsPort(app, graph),
                // The first read of the settings loads their file: on the IO dispatcher.
                settings = flow { emitAll(graph.settings) },
                io = Dispatchers.IO,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                movePause = WearSettings.moveReminderPause(app),
            )
        }
    }
}

/** [RecordingSettingsPort] over the process's [WearGraph] and the settings file. */
internal class GraphRecordingSettingsPort(private val context: Context, private val graph: WearGraph) : RecordingSettingsPort {

    override fun choices(): SourceChoices? = graph.vendor.choices

    override fun skin(): Boolean = graph.vendor.skin != null

    override fun skinAllDay(): Boolean = graph.skinAllDay

    override fun spo2(): Boolean = graph.vendor.nightSpo2 != null

    override fun sweatLoss(): Boolean = graph.vendor.sweatLoss?.isListed == true

    override fun rawMotion(): Boolean = graph.debug.isEnabled

    override fun pulseWave(): Boolean = graph.pulseWave.hasSensor

    override fun motion(): Boolean = graph.vendor.motion != null

    override fun change(change: (WatchPreferences) -> WatchPreferences) {
        WearSettings.update(context, change)
        WearAppService.settingsChanged(context)
    }
}

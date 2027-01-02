package tech.mmarca.openwatch.wear

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkFasting

/**
 * Puts the app-wide state together: what the watch recorded today, with the
 * heart rate zones on the basis the settings give now, so a maximum or a
 * resting rate the phone sends shows without the app being opened again,
 * and the entries made on the watch, which count toward the day's figures
 * the moment they are logged. Only the metrics the watch can give are
 * offered ([MetricOffer]), and the dashboard shows those of the tiles the
 * wearer chose ([WearTilePreferences]), which the tile editor changes here,
 * as the quick log's editor changes its entries ([WearQuickLogPreferences]).
 * Every screen shows its readings in the unit system the settings hold now,
 * and the phone's figures for the last days ([PhoneDays]) fill the sleep,
 * resting heart rate, active calories and distance tiles as they arrive.
 */
class WearAppViewModel(application: Application) : AndroidViewModel(application) {

    private val graph = application.wearGraph

    private val readings = WearReadingsSource(
        graph.store,
        waterGoalMl = DisplayPreferences.DEFAULT_WATER_GOAL_ML.toDouble(),
        // Read in each load, off the main thread: the vendor's sources and the settings file may load there first.
        skinAllDay = { graph.skinAllDay && graph.settings.value.let { it.skinTemperature && it.skinAllDay } },
        bodyProfile = { graph.settings.value.bodyProfile() },
        preferences = { graph.settings.value },
        loadHistory = CardioLoadHistory(application),
    )

    /** The settings as they change. The first read loads their file: collected off the main thread. */
    private val settings = flow { emitAll(graph.settings) }.flowOn(Dispatchers.IO)

    /** The days the phone put; the first read loads their file: collected off the main thread. */
    private val phoneDays = flow { emitAll(graph.phoneDays.days) }.flowOn(Dispatchers.IO)

    /** Read once, off the main thread: the sensor list and the package manager. */
    private val sensors = flow { emit(graph.sensors) }.flowOn(Dispatchers.IO)
        .combine(graph.listedSpots) { sensors, listed -> graph.withListedSpots(sensors, listed) }

    /** The fasting timer; the first read loads its file. */
    private val fasting = flow { emitAll(graph.fasting.state) }.flowOn(Dispatchers.IO)

    val uiState: StateFlow<WearUiState> =
        combine(
            readings.metrics(zoneBasis = settings.map { it.zoneBasis() }, phoneDays = phoneDays),
            readings.entries(),
            sensors,
            // The first read of the chosen tiles and quick log entries loads their files too.
            flow { emitAll(combine(graph.tiles.chosen, graph.quickLog.chosen) { tiles, items -> tiles to items }) }.flowOn(Dispatchers.IO),
            settings.map(::Shown).distinctUntilChanged(),
        ) { readings, entries, sensors, (tiles, quickLogItems), shown ->
            WearUiState(
                // The skin "now" only once the wearer switched skin temperature on all day.
                availableMetrics = MetricOffer.available(sensors.copy(skinAllDay = sensors.skinAllDay && shown.skinAllDay), withReadings = readings.metrics.keys),
                sensors = sensors,
                // The goals are the wearer's, set on the phone and kept in the watch's settings.
                metrics = readings.metrics.mapValues { (tile, state) ->
                    if (tile in shown.goals) state.copy(goal = shown.goals[tile]) else state
                },
                preferences = shown.preferences,
                sleepStages = readings.sleepStages,
                sleepNight = readings.sleepNight,
                entries = entries,
                tiles = tiles,
                quickLogItems = quickLogItems,
            )
        }.combine(fasting) { state, fasting -> state.copy(fasting = fasting) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(StopTimeoutMillis), WearUiState())

    /** Logs [value] (and [second]) of [type], entered by hand now. The write is off the main thread. */
    fun log(type: WearLinkEntry.Type, value: Double, second: Double? = null) {
        val at = System.currentTimeMillis()
        viewModelScope.launch(Dispatchers.IO) { graph.entries.log(type, value, second, atMillis = at) }
    }

    /** Starts, ends or turns off the fasting timer. */
    fun fast(action: WearLinkFasting.Action) {
        viewModelScope.launch(Dispatchers.IO) { graph.fasting.act(action) }
    }

    /** Changes the dashboard's chosen tiles: [change] gets them as they are when it runs. The write is off the main thread. */
    fun editTiles(change: (List<MetricTile>) -> List<MetricTile>) {
        viewModelScope.launch(Dispatchers.IO) { graph.tiles.edit(change) }
    }

    /** The dashboard's default tiles again. */
    fun resetTiles() {
        viewModelScope.launch(Dispatchers.IO) { graph.tiles.reset() }
    }

    /** Changes the quick log's chosen entries: [change] gets them as they are when it runs. The write is off the main thread. */
    fun editQuickLog(change: (List<QuickLogItem>) -> List<QuickLogItem>) {
        viewModelScope.launch(Dispatchers.IO) { graph.quickLog.edit(change) }
    }

    /** Every quick log entry again, in the default order. */
    fun resetQuickLog() {
        viewModelScope.launch(Dispatchers.IO) { graph.quickLog.reset() }
    }

    /** What the settings change about how the readings are shown: the unit system and the daily goals. */
    private data class Shown(val preferences: DisplayPreferences, val goals: Map<MetricTile, Double?>, val skinAllDay: Boolean) {
        constructor(settings: WatchPreferences) : this(
            DisplayPreferences(unitSystem = settings.unitSystem, waterGoalMl = settings.waterGoalMl),
            mapOf(
                MetricTile.STEPS to settings.stepGoal?.toDouble(),
                MetricTile.ACTIVE_CALORIES to settings.activeKcalGoal?.toDouble(),
                MetricTile.HYDRATION to settings.waterGoalMl.toDouble(),
            ),
            settings.skinTemperature && settings.skinAllDay,
        )
    }

    private companion object {
        const val StopTimeoutMillis = 5_000L
    }
}

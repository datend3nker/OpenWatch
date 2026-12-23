package tech.mmarca.openwatch.wear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import tech.mmarca.openwatch.wear.features.dashboard.TileChoice
import tech.mmarca.openwatch.wear.features.dashboard.dashboardDestinations
import tech.mmarca.openwatch.wear.features.fasting.fastingDestination
import tech.mmarca.openwatch.wear.features.measure.measureDestinations
import tech.mmarca.openwatch.wear.features.metric.metricDestination
import tech.mmarca.openwatch.wear.features.quicklog.QuickLogChoice
import tech.mmarca.openwatch.wear.features.quicklog.quickLogDestinations
import tech.mmarca.openwatch.wear.features.recording.workoutDestination
import tech.mmarca.openwatch.wear.features.settings.settingsDestinations
import tech.mmarca.openwatch.wear.features.status.statusDestination
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkFasting

/**
 * The whole watch UI: theme, scaffold and navigation. It renders [state],
 * hands what the wearer logs to [onLog], the tiles the wearer chooses to
 * [onEditTiles] and the quick log's entries to [onEditQuickLog], runs a
 * spot measurement through [spot] and shows the heart rate now from
 * [liveHeartRate]; nothing here reads a sensor. Each feature declares its destinations in its own package;
 * the dashboard opens a metric, the spot measurements, the quick log, the
 * workout, the tile editor and the settings, which lead on to the phone, the
 * sensor access and the link and recorder status. What only the activity
 * can do, ask for a grant or open the Bluetooth settings, comes in
 * [actions].
 *
 * A running workout, or a saved one whose summary is still open, brings the
 * workout forward when the app opens ([workoutActive]) and when the wearer
 * asks for it from outside the app, as from the watch face pill
 * ([workoutRequests]). Swiping it away while it runs leaves the recording
 * running; the dashboard's button opens it again. A screen a tile asks for
 * ([deepLink]) opens over the dashboard, unless a workout takes the screen:
 * the workout wins, and the request is dropped.
 */
@Composable
fun OpenWatchWearApp(
    state: WearUiState,
    workoutActive: Boolean = false,
    /** Bumped each time the workout is asked for from outside the app. */
    workoutRequests: Int = 0,
    /** A screen a tile asked for, `MainActivity.EXTRA_ROUTE`; null for none. Opened once, then [onDeepLinkHandled]. */
    deepLink: String? = null,
    onDeepLinkHandled: () -> Unit = {},
    /** Logs a value entered by hand now: its type, its value and the second value of a pair. */
    onLog: (type: WearLinkEntry.Type, value: Double, second: Double?) -> Unit = { _, _, _ -> },
    /** Starts, ends or turns off the fasting timer. */
    onFast: (WearLinkFasting.Action) -> Unit = {},
    /** Changes the dashboard's chosen tiles; the change gets them as they are when it runs. */
    onEditTiles: ((List<MetricTile>) -> List<MetricTile>) -> Unit = {},
    onResetTiles: () -> Unit = {},
    /** Changes the quick log's chosen entries; the change gets them as they are when it runs. */
    onEditQuickLog: ((List<QuickLogItem>) -> List<QuickLogItem>) -> Unit = {},
    onResetQuickLog: () -> Unit = {},
    /** Runs one spot measurement (`WearGraph.spot`), which keeps its reading. */
    spot: (SpotKind) -> Flow<SpotEvent> = { emptyFlow() },
    /** The heart rate now, each reading's bpm while collected (`LiveHeartRate.bpm`), for the heart rate's detail. */
    liveHeartRate: () -> Flow<Int> = { emptyFlow() },
    /** The measure list was opened: where the watch asks what the Samsung platform offers. */
    onMeasureListOpened: () -> Unit = {},
    actions: ActivityActions = ActivityActions.NONE,
) {
    // The nav graph is built once, so every destination reads the latest
    // state through this holder instead of a value captured at build time.
    val currentState by rememberUpdatedState(state)
    val currentLog by rememberUpdatedState(onLog)
    val currentSpot by rememberUpdatedState(spot)
    val currentFast by rememberUpdatedState(onFast)
    val currentListOpened by rememberUpdatedState(onMeasureListOpened)
    val currentLiveHeartRate by rememberUpdatedState(liveHeartRate)
    val currentEditTiles by rememberUpdatedState(onEditTiles)
    val currentResetTiles by rememberUpdatedState(onResetTiles)
    val tiles = remember { TileChoice(edit = { change -> currentEditTiles(change) }, reset = { currentResetTiles() }) }
    val currentEditQuickLog by rememberUpdatedState(onEditQuickLog)
    val currentResetQuickLog by rememberUpdatedState(onResetQuickLog)
    val quickLog = remember { QuickLogChoice(edit = { change -> currentEditQuickLog(change) }, reset = { currentResetQuickLog() }) }

    OpenWatchWearTheme {
        // AppScaffold draws the time once, above every screen.
        AppScaffold {
            val navController = rememberSwipeDismissableNavController()
            val openWorkout = { navController.navigate(WearRoutes.WORKOUT) { launchSingleTop = true } }
            SwipeDismissableNavHost(
                navController = navController,
                startDestination = WearRoutes.DASHBOARD,
            ) {
                dashboardDestinations(navController, { currentState }, tiles, onStartActivity = openWorkout)
                fastingDestination({ currentState }) { currentFast(it) }
                metricDestination(navController, { currentState }) { currentLiveHeartRate() }
                measureDestinations(navController, { currentState }, spot = { kind -> currentSpot(kind) }, onListOpened = { currentListOpened() })
                quickLogDestinations(navController, { currentState }, quickLog) { type, value, second -> currentLog(type, value, second) }
                settingsDestinations(navController, actions)
                statusDestination(actions)
                workoutDestination(navController) { currentState }
            }
            LaunchedEffect(workoutActive, workoutRequests) {
                if (workoutActive && navController.currentDestination?.route != WearRoutes.WORKOUT) openWorkout()
            }
            LaunchedEffect(deepLink) {
                val route = deepLink ?: return@LaunchedEffect
                // The workout wins; a route this build does not let a tile open is ignored.
                if (!workoutActive && WearRoutes.isDeepLinkable(route)) {
                    navController.navigate(route) {
                        popUpTo(WearRoutes.DASHBOARD)
                        launchSingleTop = true
                    }
                }
                onDeepLinkHandled()
            }
        }
    }
}

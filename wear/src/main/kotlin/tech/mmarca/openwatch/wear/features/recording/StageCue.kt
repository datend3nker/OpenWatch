package tech.mmarca.openwatch.wear.features.recording

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.workout.GoalStageView

/** How long the goal page shows by itself when a stage changes, before the page the wearer was on comes back. */
internal const val STAGE_PEEK_MILLIS = 3_500L

/** How long "Lap 3" shows after a lap marker. */
internal const val LAP_FLASH_MILLIS = 1_500L

/** A number that changes whenever the plan's stage does; null for a view that has no stages. */
internal fun stageKeyOf(view: GoalStageView?): Int? = when (view) {
    is GoalStageView.PlanStage -> view.index
    is GoalStageView.IntervalRound -> view.round * 2 + if (view.work) 0 else 1
    is GoalStageView.PlanDone -> Int.MAX_VALUE
    else -> null
}

/**
 * The cues of a stage that changed (by itself or by the button's second tap) and of a lap marker. The recorder's
 * own buzz is felt at once; here the screen shows what happened: the goal page for [STAGE_PEEK_MILLIS], then back to the
 * page the wearer was on if they have not moved on, and "Lap n" for a marker. Only a change is shown, not the first
 * state seen, and nothing is drawn or computed in between.
 */
@Composable
internal fun StageCueEffect(screenState: RecordingScreenState, state: RecordingUiState) {
    val context = LocalContext.current
    val goalIndex = screenState.pages.indexOf(WorkoutPage.GOAL)
    val key = stageKeyOf(state.goalStage)
    LaunchedEffect(key, goalIndex) {
        val previous = screenState.seenStage
        screenState.seenStage = key
        if (previous == null || key == null || previous == key || goalIndex < 0) return@LaunchedEffect
        val pager = screenState.pagerState
        val back = pager.currentPage
        if (back == goalIndex) return@LaunchedEffect
        if (animationsOn(context)) pager.animateScrollToPage(goalIndex) else pager.scrollToPage(goalIndex)
        delay(STAGE_PEEK_MILLIS)
        if (pager.currentPage == goalIndex) pager.scrollToPage(back.coerceAtMost(pager.pageCount - 1))
    }
    var flash by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(state.laps) {
        val before = screenState.seenLaps
        screenState.seenLaps = state.laps
        if (before == null || state.laps <= before) return@LaunchedEffect
        flash = state.laps
        delay(LAP_FLASH_MILLIS)
        flash = null
    }
    flash?.let { lap ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = stringResource(R.string.goal_lap_marker, lap), style = MaterialTheme.typography.titleLarge)
        }
    }
}

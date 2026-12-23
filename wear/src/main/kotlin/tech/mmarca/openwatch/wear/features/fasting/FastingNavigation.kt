package tech.mmarca.openwatch.wear.features.fasting

import androidx.navigation.NavGraphBuilder
import androidx.wear.compose.navigation.composable
import tech.mmarca.openwatch.wear.WearRoutes
import tech.mmarca.openwatch.wear.WearUiState
import tech.mmarca.openwatch.wearlink.WearLinkFasting

/** The fasting timer, `fasting`, whose taps go to [act]. [state] is read at each composition. */
internal fun NavGraphBuilder.fastingDestination(state: () -> WearUiState, act: (WearLinkFasting.Action) -> Unit) {
    composable(WearRoutes.FASTING) {
        FastingScreen(state().fasting, act)
    }
}

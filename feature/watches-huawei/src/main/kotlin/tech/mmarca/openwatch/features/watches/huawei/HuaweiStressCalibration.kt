package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.ui.components.SwitchRow
import tech.mmarca.openwatch.ui.theme.Spacing

/** What the stress setting and its calibration do. */
class HuaweiStressActions(
    val onSwitch: (Boolean) -> Unit = {},
    val onMeasureAgain: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onClose: () -> Unit = {},
)

/** The band's stress switch, and under it, once on, the way to calibrate it again. */
@Composable
internal fun StressSetting(on: Boolean, actions: HuaweiStressActions) {
    SwitchRow(
        title = stringResource(R.string.huawei_settings_stress),
        checked = on,
        onCheckedChange = actions.onSwitch,
        body = stringResource(R.string.huawei_settings_stress_body),
    )
    if (on) {
        TextButton(onClick = actions.onMeasureAgain, modifier = Modifier.padding(horizontal = Spacing.sm)) {
            Text(stringResource(R.string.huawei_settings_stress_again))
        }
    }
}

/** The calibration, step by step: what to do, the minute's countdown, and how it ended. */
@Composable
internal fun StressCalibrationDialog(step: HuaweiStressCalibrationUi, actions: HuaweiStressActions) {
    val measuring = step is HuaweiStressCalibrationUi.Measuring
    if (measuring) KeepScreenOn()
    AlertDialog(
        onDismissRequest = { if (!measuring) actions.onClose() },
        title = { Text(stringResource(R.string.huawei_stress_calibration)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Text(message(step))
                if (step is HuaweiStressCalibrationUi.Measuring) {
                    LinearProgressIndicator(
                        progress = { 1f - step.secondsLeft / MEASURE_SECONDS },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            when (step) {
                HuaweiStressCalibrationUi.Intro -> TextButton(onClick = actions.onStart) { Text(stringResource(R.string.huawei_stress_calibration_start)) }
                is HuaweiStressCalibrationUi.Failed -> TextButton(onClick = actions.onStart) { Text(stringResource(R.string.huawei_stress_calibration_retry)) }
                is HuaweiStressCalibrationUi.Done -> TextButton(onClick = actions.onClose) { Text(stringResource(UiR.string.action_ok)) }
                is HuaweiStressCalibrationUi.Measuring -> Unit
            }
        },
        dismissButton = {
            if (step !is HuaweiStressCalibrationUi.Done) TextButton(onClick = actions.onClose) { Text(stringResource(UiR.string.action_cancel)) }
        },
    )
}

@Composable
private fun message(step: HuaweiStressCalibrationUi): String = when (step) {
    HuaweiStressCalibrationUi.Intro -> stringResource(R.string.huawei_stress_calibration_intro)
    is HuaweiStressCalibrationUi.Measuring -> stringResource(R.string.huawei_stress_calibration_measuring, step.secondsLeft)
    is HuaweiStressCalibrationUi.Done -> stringResource(
        if (step.kept) R.string.huawei_stress_calibration_kept else R.string.huawei_stress_calibration_done,
        step.score,
        stringResource(stressLevel(step.level.toLong())),
    )
    is HuaweiStressCalibrationUi.Failed ->
        stringResource(if (step.unsteady) R.string.huawei_stress_calibration_unsteady else R.string.huawei_stress_calibration_unreachable)
}

/** The screen stays on for the minute: a phone that sleeps may let the band's link go. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

private const val MEASURE_SECONDS = 60f

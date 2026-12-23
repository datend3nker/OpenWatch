package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tech.mmarca.openwatch.core.ui.R as UiR

/** Which location request the disclosure stands before. */
internal enum class HuaweiGpsAsk {
    /** The location itself, then "all the time". */
    LOCATION,

    /** "All the time" alone, the location being granted. */
    ALL_TIME,
}

/**
 * What the phone's GPS for a band's workout does with the location, said before Android asks for
 * it: that the location is collected even when the app is closed or not in use, what for, and
 * that it goes only to the band. Google Play asks this of an app that uses the location in the
 * background, right before the request; [onContinue] makes the request, and nothing is asked
 * on [onDismiss].
 */
@Composable
internal fun HuaweiGpsDisclosure(onContinue: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.huawei_gps_disclosure_title)) },
        text = { Text(stringResource(R.string.huawei_gps_disclosure_body)) },
        confirmButton = { TextButton(onClick = onContinue) { Text(stringResource(R.string.huawei_gps_disclosure_continue)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.action_not_now)) } },
    )
}

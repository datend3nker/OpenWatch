package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openwatch.devices.huawei.HuaweiBridgeAgnss
import tech.mmarca.openwatch.devices.huawei.HuaweiBridgePredicted
import tech.mmarca.openwatch.devices.huawei.HuaweiEphemerisImport
import tech.mmarca.openwatch.features.watches.SyncDetailsDialog
import tech.mmarca.openwatch.features.watches.syncDetailsReport
import tech.mmarca.openwatch.ui.components.OpenWatchOutlinedButton
import tech.mmarca.openwatch.ui.components.SwitchCard
import tech.mmarca.openwatch.ui.components.formatDeviceTime
import tech.mmarca.openwatch.ui.theme.Spacing

/** The satellite data section's state and what it does. */
class HuaweiEphemerisSection(
    val state: HuaweiEphemerisUiState = HuaweiEphemerisUiState(),
    val onSwitch: (Boolean) -> Unit = {},
    val onImport: () -> Unit = {},
    /** The satellite data's log lines while shown, and the app's version their report names. */
    val details: List<String>? = null,
    val appVersion: String = "",
    val onShowDetails: () -> Unit = {},
    val onDismissDetails: () -> Unit = {},
)

/**
 * The watch's satellite data, shown once a watch asked for it: the switch, with what it does and
 * what can go wrong, and while on, the package kept and its import, and what the watch last asked for.
 * Its details, on or off, show each step of the watch's updates, to copy or share.
 */
@Composable
internal fun HuaweiEphemerisCard(section: HuaweiEphemerisSection) {
    val state = section.state
    SwitchCard(
        title = stringResource(R.string.huawei_ephemeris_title),
        checked = state.on,
        onCheckedChange = section.onSwitch,
        body = stringResource(R.string.huawei_ephemeris_body),
    )
    if (state.on) SwitchedOn(state, section.onImport)
    TextButton(onClick = section.onShowDetails) { Text(stringResource(R.string.huawei_ephemeris_details)) }
    section.details?.let { lines ->
        val title = stringResource(R.string.huawei_ephemeris_details)
        val report = remember(lines, section.appVersion) { syncDetailsReport("Huawei satellite data details", section.appVersion, lines) }
        SyncDetailsDialog(title, report, section.onDismissDetails)
    }
}

/** While on: where the data comes from, the package kept and its import, and what the watch last asked for. */
@Composable
private fun SwitchedOn(state: HuaweiEphemerisUiState, onImport: () -> Unit) {
    val bridgeAt = state.bridgeAt?.let(::formatDeviceTime)
    Note(
        when {
            !state.bridgeInstalled -> stringResource(R.string.huawei_ephemeris_bridge_missing)
            state.bridge is HuaweiBridgeAgnss.Ready && bridgeAt != null -> stringResource(R.string.huawei_ephemeris_bridge_ready, bridgeAt)
            state.bridge is HuaweiBridgeAgnss.Off -> stringResource(R.string.huawei_ephemeris_bridge_off)
            state.bridge is HuaweiBridgeAgnss.Failed && bridgeAt != null -> stringResource(R.string.huawei_ephemeris_bridge_failed, bridgeAt)
            else -> stringResource(R.string.huawei_ephemeris_bridge_waiting)
        },
        error = state.bridge is HuaweiBridgeAgnss.Off || state.bridge is HuaweiBridgeAgnss.Failed,
    )
    PredictedNote(state)
    OpenWatchOutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
        Icon(imageVector = Icons.Outlined.SatelliteAlt, contentDescription = null, modifier = Modifier.size(IconSize))
        Spacer(modifier = Modifier.width(Spacing.sm))
        Text(stringResource(R.string.huawei_ephemeris_import))
    }
    val held = state.held
    Note(if (held == null) stringResource(R.string.huawei_ephemeris_none) else stringResource(R.string.huawei_ephemeris_held, formatDeviceTime(java.time.Instant.ofEpochMilli(held.madeAtMillis))))
    state.askedAt?.let { at ->
        val time = formatDeviceTime(at)
        Note(state.wanted?.let { stringResource(R.string.huawei_ephemeris_asked, time, it) } ?: stringResource(R.string.huawei_ephemeris_asked_unknown, time))
    }
    when (state.imported) {
        HuaweiEphemerisImport.IMPORTED -> Note(stringResource(R.string.huawei_ephemeris_imported))
        HuaweiEphemerisImport.NOT_A_PACKAGE -> Note(stringResource(R.string.huawei_ephemeris_not_a_package), error = true)
        HuaweiEphemerisImport.UNREADABLE -> Note(stringResource(R.string.huawei_ephemeris_unreadable), error = true)
        null -> Unit
    }
}

/** What OpenBridge last gave for the predicted orbits the watch asks for after the current ones; nothing before it was asked. */
@Composable
private fun PredictedNote(state: HuaweiEphemerisUiState) {
    val at = state.predictedAt?.let(::formatDeviceTime) ?: return
    when (state.predicted) {
        is HuaweiBridgePredicted.Ready -> Note(stringResource(R.string.huawei_ephemeris_predicted_ready, at))
        HuaweiBridgePredicted.Off -> Note(stringResource(R.string.huawei_ephemeris_predicted_off), error = true)
        HuaweiBridgePredicted.Old -> Note(stringResource(R.string.huawei_ephemeris_predicted_old), error = true)
        HuaweiBridgePredicted.Failed -> Note(stringResource(R.string.huawei_ephemeris_predicted_failed, at), error = true)
        HuaweiBridgePredicted.Missing, null -> Unit
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private val IconSize = 18.dp

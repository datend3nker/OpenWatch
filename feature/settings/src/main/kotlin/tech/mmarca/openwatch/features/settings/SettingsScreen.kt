package tech.mmarca.openwatch.features.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.domain.preferences.UnitSystem
import tech.mmarca.openwatch.domain.preferences.UnitSystemPreference
import tech.mmarca.openwatch.features.watches.NotificationAccessDisclosureDialog
import tech.mmarca.openwatch.ui.components.LocalSnackbarHostState
import tech.mmarca.openwatch.ui.components.InfoButton
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.ScreenColumn
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.components.SwitchCard
import tech.mmarca.openwatch.ui.components.rememberRuntimePermissionRequester
import tech.mmarca.openwatch.ui.theme.OpenWatchTheme
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The Settings destination: the only place that knows the ViewModel. It starts the system
 * screens the rows lead to and owns the notification disclosure; [SettingsScreen] draws.
 */
@Composable
fun SettingsRoute(
    onOpenHealthConnect: () -> Unit,
    onOpenBodyProfile: () -> Unit,
    onOpenConnectedApps: () -> Unit,
    /** The list of the health data the app reads and writes, the app's own activity. */
    onOpenHealthData: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showNotificationDisclosure by rememberSaveable { mutableStateOf(false) }
    val privacyPolicyUrl = stringResource(R.string.settings_privacy_policy_url)
    val noBrowserMessage = stringResource(R.string.settings_privacy_policy_no_browser, privacyPolicyUrl)
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    var locationGranted by remember { mutableStateOf(hasLocationGrant(context)) }
    // Which switch asked for the location grant, to set it once granted.
    var locationForGps by rememberSaveable { mutableStateOf(false) }
    val locationRequester = rememberRuntimePermissionRequester { granted ->
        locationGranted = hasLocationGrant(context)
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            if (locationForGps) viewModel.setPhoneGpsForWatch(true) else viewModel.setPhoneFallbackRecording(true)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        locationGranted = hasLocationGrant(context)
        viewModel.refresh()
    }

    SettingsScreen(
        state = state,
        onOpenHealthConnect = onOpenHealthConnect,
        onOpenBodyProfile = onOpenBodyProfile,
        onOpenConnectedApps = onOpenConnectedApps,
        onSyncEnabledChange = viewModel::setSyncEnabled,
        onWriteRespiratoryRateChange = viewModel::setWriteRespiratoryRate,
        onWriteSleepBesideOthersChange = viewModel::setWriteSleepBesideOthers,
        onUnitSystemChange = viewModel::setUnitSystemPreference,
        onAutoConfirmNapsChange = viewModel::setAutoConfirmNaps,
        onRecordNapCandidatesChange = viewModel::setRecordNapCandidates,
        phoneLocationGranted = locationGranted,
        onPhoneFallbackRecordingChange = { enabled ->
            when {
                !enabled -> viewModel.setPhoneFallbackRecording(false)
                locationGranted -> viewModel.setPhoneFallbackRecording(true)
                // The notification grant is asked with it: the training's ongoing notice shows only with it.
                else -> {
                    locationForGps = false
                    locationRequester.request(phoneFallbackPermissions())
                }
            }
        },
        onPhoneGpsForWatchChange = { enabled ->
            when {
                !enabled -> viewModel.setPhoneGpsForWatch(false)
                locationGranted -> viewModel.setPhoneGpsForWatch(true)
                else -> {
                    locationForGps = true
                    locationRequester.request(phoneFallbackPermissions())
                }
            }
        },
        onOpenNotificationAccess = {
            if (state.notificationAccessGranted) {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } else {
                showNotificationDisclosure = true
            }
        },
        onOpenHealthData = onOpenHealthData,
        onOpenPrivacyPolicy = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, privacyPolicyUrl.toUri()))
            } catch (_: ActivityNotFoundException) {
                // This app needs no browser, so some phones that run it have none.
                scope.launch { snackbar.showSnackbar(noBrowserMessage, duration = SnackbarDuration.Long) }
            }
        },
    )

    if (showNotificationDisclosure) {
        NotificationAccessDisclosureDialog(
            title = stringResource(UiR.string.settings_watch_notifications_disclosure_title),
            body = stringResource(UiR.string.settings_watch_notifications_disclosure_body),
            onAccept = {
                showNotificationDisclosure = false
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            onDecline = { showNotificationDisclosure = false },
        )
    }
}

/** Settings as drawn from [state]: every action goes out through its lambda. */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onOpenHealthConnect: () -> Unit,
    onOpenBodyProfile: () -> Unit,
    onOpenConnectedApps: () -> Unit,
    onSyncEnabledChange: (Boolean) -> Unit,
    onWriteRespiratoryRateChange: (Boolean) -> Unit,
    onWriteSleepBesideOthersChange: (Boolean) -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenHealthData: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    modifier: Modifier = Modifier,
    onUnitSystemChange: (UnitSystemPreference) -> Unit = {},
    onAutoConfirmNapsChange: (Boolean) -> Unit = {},
    onRecordNapCandidatesChange: (Boolean) -> Unit = {},
    phoneLocationGranted: Boolean = true,
    onPhoneFallbackRecordingChange: (Boolean) -> Unit = {},
    onPhoneGpsForWatchChange: (Boolean) -> Unit = {},
) {
    ScreenColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        SectionHeader(stringResource(UiR.string.home_health_connect))
        SettingsRow(
            title = stringResource(R.string.settings_health_connect_permissions),
            info = stringResource(UiR.string.home_health_connect_body),
            onClick = onOpenHealthConnect,
        )
        SwitchCard(
            title = stringResource(UiR.string.hc_setup_sync_title),
            info = stringResource(UiR.string.hc_setup_sync_body),
            checked = state.syncEnabled,
            onCheckedChange = onSyncEnabledChange,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchCard(
            title = stringResource(R.string.settings_respiratory_rate_title),
            info = stringResource(R.string.settings_respiratory_rate_body),
            checked = state.writeRespiratoryRate,
            onCheckedChange = onWriteRespiratoryRateChange,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchCard(
            title = stringResource(R.string.settings_sleep_beside_others_title),
            info = stringResource(R.string.settings_sleep_beside_others_body),
            checked = state.writeSleepBesideOthers,
            onCheckedChange = onWriteSleepBesideOthersChange,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchCard(
            title = stringResource(R.string.settings_auto_confirm_naps_title),
            info = stringResource(R.string.settings_auto_confirm_naps_body),
            checked = state.autoConfirmNaps,
            onCheckedChange = onAutoConfirmNapsChange,
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.debugRows) {
            SwitchCard(
                title = stringResource(R.string.settings_record_nap_candidates_title),
                info = stringResource(R.string.settings_record_nap_candidates_body),
                checked = state.recordNapCandidates,
                onCheckedChange = onRecordNapCandidatesChange,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SettingsRow(
            title = stringResource(R.string.settings_elevation_title),
            // How many tiles are held is what holds now, so it stays in the list; nothing opens.
            body = elevationTilesText(state.elevationTiles, state.elevationTilesFrom),
            info = stringResource(R.string.settings_elevation_info),
            onClick = null,
        )
        SettingsRow(
            title = stringResource(UiR.string.health_data_title),
            info = stringResource(R.string.health_data_open_body),
            onClick = onOpenHealthData,
        )
        SectionHeader(stringResource(R.string.settings_section_you))
        SettingsRow(
            title = stringResource(R.string.body_profile_title),
            info = stringResource(R.string.body_profile_settings_body),
            onClick = onOpenBodyProfile,
        )
        UnitsCard(
            selected = state.unitSystemPreference,
            resolved = state.unitSystem,
            decidedBy = state.unitsDecidedBy,
            onSelect = onUnitSystemChange,
        )
        SectionHeader(stringResource(R.string.settings_section_access))
        PhoneLocationSwitches(state, phoneLocationGranted, onPhoneFallbackRecordingChange, onPhoneGpsForWatchChange)
        SettingsRow(
            title = stringResource(R.string.connected_apps_title),
            info = stringResource(R.string.connected_apps_settings_body),
            onClick = onOpenConnectedApps,
        )
        SettingsRow(
            title = stringResource(R.string.settings_notification_access_title),
            // Whether it is granted holds now, so it stays in the list.
            body = stringResource(
                if (state.notificationAccessGranted) {
                    R.string.settings_notification_access_granted
                } else {
                    R.string.settings_notification_access_body
                },
            ),
            onClick = onOpenNotificationAccess,
        )
        SectionHeader(stringResource(R.string.settings_section_about))
        SettingsRow(
            title = stringResource(R.string.privacy_policy_title),
            info = stringResource(R.string.settings_privacy_policy_body),
            onClick = onOpenPrivacyPolicy,
        )
        Text(
            text = stringResource(R.string.settings_about_version, state.versionName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.md),
        )
        Text(
            text = stringResource(R.string.settings_app_publisher),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.settings_about_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    OpenWatchTheme {
        SettingsScreen(
            state = SettingsUiState(syncEnabled = true, notificationAccessGranted = true, versionName = "0.4.1"),
            onOpenHealthConnect = {},
            onOpenBodyProfile = {},
            onOpenConnectedApps = {},
            onSyncEnabledChange = {},
            onWriteRespiratoryRateChange = {},
            onWriteSleepBesideOthersChange = {},
            onOpenNotificationAccess = {},
            onOpenHealthData = {},
            onOpenPrivacyPolicy = {},
        )
    }
}

/**
 * System, metric or imperial, as OpenVitals offers them. While a connected app decides the units
 * ([decidedBy]) the choice shows its and cannot be changed here.
 */
@Composable
private fun UnitsCard(
    selected: UnitSystemPreference,
    resolved: UnitSystem,
    decidedBy: String?,
    onSelect: (UnitSystemPreference) -> Unit,
) {
    OpenWatchCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
            val title = stringResource(R.string.settings_units_title)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                InfoButton(title = title, info = stringResource(R.string.settings_units_body))
            }
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)) {
                UnitSystemPreference.entries.forEachIndexed { index, preference ->
                    SegmentedButton(
                        selected = selected == preference,
                        onClick = { onSelect(preference) },
                        enabled = decidedBy == null,
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = UnitSystemPreference.entries.size),
                        label = { Text(stringResource(unitLabel(preference))) },
                    )
                }
            }
            val note = when {
                decidedBy != null -> stringResource(R.string.settings_units_decided_by, decidedBy)
                selected == UnitSystemPreference.SYSTEM -> stringResource(
                    R.string.settings_unit_follow_system_body,
                    stringResource(if (resolved == UnitSystem.IMPERIAL) R.string.settings_unit_imperial else R.string.settings_unit_metric),
                )
                else -> null
            }
            note?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.sm),
                )
            }
        }
    }
}

private fun unitLabel(preference: UnitSystemPreference): Int = when (preference) {
    UnitSystemPreference.SYSTEM -> R.string.settings_unit_system
    UnitSystemPreference.METRIC -> R.string.settings_unit_metric
    UnitSystemPreference.IMPERIAL -> R.string.settings_unit_imperial
}

/** What the elevation row says: the tiles a connected app handed over, or that there are none. */
@Composable
private fun elevationTilesText(count: Int, fromApp: String?): String = when {
    count == 0 -> stringResource(R.string.settings_elevation_none)
    fromApp != null -> pluralStringResource(R.plurals.settings_elevation_tiles_from, count, count, fromApp)
    else -> pluralStringResource(R.plurals.settings_elevation_tiles, count, count)
}

/**
 * A row that opens a screen: its [title], what holds now ([body]) and what it is behind an
 * [InfoButton] ([info]). Without [onClick] it only says what holds.
 */
@Composable
private fun SettingsRow(title: String, onClick: (() -> Unit)?, body: String? = null, info: String? = null) {
    OpenWatchCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.sm, bottom = Spacing.sm)
                .heightIn(min = 48.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                body?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            info?.let { InfoButton(title = title, info = it) }
        }
    }
}

/** The two uses of the phone's GPS for a training another app started: taking it over, and giving the watch positions. */
@Composable
private fun PhoneLocationSwitches(
    state: SettingsUiState,
    granted: Boolean,
    onFallbackChange: (Boolean) -> Unit,
    onPhoneGpsChange: (Boolean) -> Unit,
) {
    SwitchCard(
        title = stringResource(R.string.settings_phone_fallback_title),
        info = stringResource(
            if (state.phoneFallbackRecording && !granted) R.string.settings_phone_fallback_no_location else R.string.settings_phone_fallback_body,
        ),
        checked = state.phoneFallbackRecording,
        onCheckedChange = onFallbackChange,
        modifier = Modifier.fillMaxWidth(),
    )
    SwitchCard(
        title = stringResource(R.string.settings_phone_gps_title),
        info = stringResource(
            if (state.phoneGpsForWatch && !granted) R.string.settings_phone_gps_no_location else R.string.settings_phone_gps_body,
        ),
        checked = state.phoneGpsForWatch,
        onCheckedChange = onPhoneGpsChange,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun hasLocationGrant(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** The location grant the phone's recording needs, and on Android 13 and later the notification one that shows it. */
private fun phoneFallbackPermissions(): List<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

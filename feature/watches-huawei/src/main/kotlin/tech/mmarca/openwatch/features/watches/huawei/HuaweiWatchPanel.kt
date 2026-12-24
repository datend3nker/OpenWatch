package tech.mmarca.openwatch.features.watches.huawei

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openwatch.core.presentation.resolve
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncUiState
import tech.mmarca.openwatch.devices.huawei.HuaweiCameraRelay
import tech.mmarca.openwatch.devices.huawei.HuaweiMusicSend
import tech.mmarca.openwatch.devices.huawei.HuaweiRouteSend
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.devices.huawei.R as HuaweiDeviceR
import tech.mmarca.openwatch.features.device.R as DeviceR
import tech.mmarca.openwatch.features.watches.SyncDetailsCard
import tech.mmarca.openwatch.features.watches.SyncOutcomeSummary
import tech.mmarca.openwatch.features.watches.WatchDevicePanel
import tech.mmarca.openwatch.features.watches.toScreenError
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.OpenWatchOutlinedButton
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.components.SwitchCard
import tech.mmarca.openwatch.ui.components.formatDeviceTime
import tech.mmarca.openwatch.ui.theme.Spacing

/** The Huawei half of the device destination: the only place that knows the panel's ViewModel. */
@Composable
fun HuaweiWatchPanelRoute(
    device: BleSensorDevice,
    sync: DeviceSyncUiState,
    onSync: () -> Unit,
    onAllowSyncGrants: (Set<String>) -> Unit,
    onOpenData: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenAlarms: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFaces: () -> Unit,
    viewModel: HuaweiWatchPanelViewModel = hiltViewModel(),
    routes: HuaweiRouteViewModel = hiltViewModel(),
    music: HuaweiMusicViewModel = hiltViewModel(),
    satellites: HuaweiEphemerisViewModel = hiltViewModel(),
    content: @Composable (WatchDevicePanel) -> Unit,
) {
    val band by viewModel.band.collectAsStateWithLifecycle()
    val route by routes.state.collectAsStateWithLifecycle()
    // Any file: a GPX file has no type every file manager knows.
    val pickRoute = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(routes::send) }
    val songs by music.state.collectAsStateWithLifecycle()
    val pickSongs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> music.send(uris) }
    val ephemeris by satellites.state.collectAsStateWithLifecycle()
    val satelliteDetails by satellites.details.collectAsStateWithLifecycle()
    val pickEphemeris = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(satellites::import) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { satellites.refresh() }
    val find by viewModel.find.collectAsStateWithLifecycle()
    val syncDetails by viewModel.syncDetails.collectAsStateWithLifecycle()
    val pairAgain by viewModel.pairAgain.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The calendar goes to the band only with the permission: switching on asks for it first.
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) viewModel.setCalendar(true) }
    // The phone's GPS: location first, then "all the time", which Android asks for on its own page.
    // What the location is used for is said first (HuaweiGpsDisclosure), as Google Play asks.
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            viewModel.setPhoneGps(true)
            if (!context.hasBackgroundLocation()) askBackground.askAllTime()
        }
    }
    var gpsAsk by remember { mutableStateOf<HuaweiGpsAsk?>(null) }
    gpsAsk?.let { ask ->
        HuaweiGpsDisclosure(
            onContinue = {
                gpsAsk = null
                when (ask) {
                    HuaweiGpsAsk.LOCATION ->
                        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    HuaweiGpsAsk.ALL_TIME -> askBackground.askAllTime()
                }
            },
            onDismiss = { gpsAsk = null },
        )
    }
    LaunchedEffect(sync.isSyncingDevice(device.id), device.lastSyncedAt) { viewModel.refresh() }
    content(
        huaweiWatchPanel(
            device, sync, band, onSync, onAllowSyncGrants, onOpenData, onOpenNotifications, viewModel::setNotifications,
            find = find,
            onToggleFind = { viewModel.toggleFind(device) },
            route = route,
            onSendRoute = { pickRoute.launch(arrayOf("*/*")) },
            music = songs,
            onSendMusic = { pickSongs.launch(arrayOf("audio/*")) },
            ephemeris = HuaweiEphemerisSection(
                state = ephemeris,
                onSwitch = satellites::setOn,
                onImport = { pickEphemeris.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                details = satelliteDetails,
                appVersion = viewModel.appVersion,
                onShowDetails = satellites::showDetails,
                onDismissDetails = satellites::dismissDetails,
            ),
            onOpenAlarms = onOpenAlarms,
            onOpenSettings = onOpenSettings,
            onOpenFaces = onOpenFaces,
            onOpenCamera = {
                context.startActivity(android.content.Intent(HuaweiCameraRelay.ACTION_CAMERA).setPackage(context.packageName))
            },
            gpsAllTime = context.hasBackgroundLocation(),
            onPhoneGpsChange = { on ->
                when {
                    !on -> viewModel.setPhoneGps(false)
                    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                        gpsAsk = HuaweiGpsAsk.LOCATION
                    else -> {
                        viewModel.setPhoneGps(true)
                        if (!context.hasBackgroundLocation()) gpsAsk = HuaweiGpsAsk.ALL_TIME
                    }
                }
            },
            onAllowGpsAllTime = { gpsAsk = HuaweiGpsAsk.ALL_TIME },
            onAsHuaweiPhoneChange = viewModel::setAsHuaweiPhone,
            onPhoneWorkoutChange = viewModel::setPhoneWorkout,
            onCalendarChange = { on ->
                when {
                    !on -> viewModel.setCalendar(false)
                    context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED -> viewModel.setCalendar(true)
                    else -> askCalendar.launch(Manifest.permission.READ_CALENDAR)
                }
            },
            details = HuaweiSyncDetails(syncDetails, viewModel.appVersion, viewModel::showSyncDetails, viewModel::dismissSyncDetails),
            pairAgain = pairAgain,
            // Paired again, the band is synced at once: that is what the wearer came for, and it clears the last sync's failure.
            onPairAgain = { viewModel.pairAgain(device, onPaired = onSync) },
        ),
    )
}

/** The panel: the sync under the header, and what the band is after it. */
internal fun huaweiWatchPanel(
    device: BleSensorDevice,
    sync: DeviceSyncUiState,
    band: HuaweiBandRow,
    onSync: () -> Unit,
    onAllowSyncGrants: (Set<String>) -> Unit,
    onOpenData: () -> Unit,
    onOpenNotifications: () -> Unit = {},
    onNotificationsChange: (Boolean) -> Unit = {},
    find: HuaweiFindState = HuaweiFindState(),
    onToggleFind: () -> Unit = {},
    route: HuaweiRouteUiState = HuaweiRouteUiState(),
    onSendRoute: () -> Unit = {},
    music: HuaweiMusicUiState = HuaweiMusicUiState(),
    onSendMusic: () -> Unit = {},
    ephemeris: HuaweiEphemerisSection = HuaweiEphemerisSection(),
    onOpenAlarms: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenFaces: () -> Unit = {},
    onCalendarChange: (Boolean) -> Unit = {},
    onOpenCamera: () -> Unit = {},
    gpsAllTime: Boolean = true,
    onPhoneGpsChange: (Boolean) -> Unit = {},
    onAllowGpsAllTime: () -> Unit = {},
    onAsHuaweiPhoneChange: (Boolean) -> Unit = {},
    onPhoneWorkoutChange: (Boolean) -> Unit = {},
    details: HuaweiSyncDetails = HuaweiSyncDetails(),
    pairAgain: HuaweiPairAgainState = HuaweiPairAgainState(),
    onPairAgain: () -> Unit = {},
) = WatchDevicePanel(
    saysNeverSynced = device.lastSyncedAt == null,
    afterHeader = {
        HuaweiSyncCard(device, sync, band.refused, onSync, onAllowSyncGrants)
        if (band.refused || pairAgain.running || pairAgain.failure != null) HuaweiPairAgainCard(pairAgain, onPairAgain)
        OpenWatchOutlinedButton(onClick = onOpenData, modifier = Modifier.fillMaxWidth()) {
            Icon(imageVector = Icons.Outlined.Insights, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(stringResource(R.string.huawei_band_data))
        }
        if (band.hasAlarms) {
            OpenWatchOutlinedButton(onClick = onOpenAlarms, modifier = Modifier.fillMaxWidth()) {
                Icon(imageVector = Icons.Outlined.Alarm, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
                Spacer(modifier = Modifier.width(Spacing.sm))
                Text(stringResource(R.string.huawei_alarms))
            }
        }
        if (band.canFind) HuaweiFindButton(find, onToggleFind)
        if (route.available) HuaweiRouteButton(route, onSendRoute)
        if (music.available) HuaweiMusicButton(music, onSendMusic)
        if (band.hasFaces) {
            OpenWatchOutlinedButton(onClick = onOpenFaces, modifier = Modifier.fillMaxWidth()) {
                Icon(imageVector = Icons.Outlined.Palette, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
                Spacer(modifier = Modifier.width(Spacing.sm))
                Text(stringResource(R.string.huawei_faces))
            }
        }
        if (band.hasCamera) {
            OpenWatchOutlinedButton(onClick = onOpenCamera, modifier = Modifier.fillMaxWidth()) {
                Icon(imageVector = Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
                Spacer(modifier = Modifier.width(Spacing.sm))
                Text(stringResource(R.string.huawei_camera))
            }
        }
        OpenWatchOutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Icon(imageVector = Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(stringResource(R.string.huawei_settings))
        }
        HuaweiBandCard(band)
    },
    afterSchedule = {
        SwitchCard(
            title = stringResource(R.string.huawei_notifications_title),
            checked = band.notifications,
            onCheckedChange = onNotificationsChange,
            body = stringResource(R.string.huawei_notifications_body),
        )
        OpenWatchOutlinedButton(onClick = onOpenNotifications, modifier = Modifier.fillMaxWidth()) {
            Icon(imageVector = Icons.Outlined.Notifications, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(stringResource(R.string.huawei_notifications_apps))
        }
        if (band.hasGps) {
            SwitchCard(
                title = stringResource(R.string.huawei_gps_title),
                checked = band.phoneGps,
                onCheckedChange = onPhoneGpsChange,
                body = stringResource(R.string.huawei_gps_body),
            )
            if (band.phoneGps && !gpsAllTime) {
                Text(stringResource(R.string.huawei_gps_all_time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OpenWatchOutlinedButton(onClick = onAllowGpsAllTime, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.huawei_gps_allow_all_time))
                }
            }
            SwitchCard(
                title = stringResource(R.string.huawei_as_huawei_phone_title),
                checked = band.asHuaweiPhone,
                onCheckedChange = onAsHuaweiPhoneChange,
                body = stringResource(R.string.huawei_as_huawei_phone_body),
            )
        }
        if (band.hasCalendar) {
            SwitchCard(
                title = stringResource(R.string.huawei_calendar_title),
                checked = band.calendar,
                onCheckedChange = onCalendarChange,
                body = stringResource(R.string.huawei_calendar_body),
            )
        }
        if (band.hasPhoneWorkout) {
            SwitchCard(
                title = stringResource(R.string.huawei_phone_workout_title),
                checked = band.phoneWorkout,
                onCheckedChange = onPhoneWorkoutChange,
                body = stringResource(R.string.huawei_phone_workout_body),
            )
        }
        if (ephemeris.state.askedAt != null) HuaweiEphemerisCard(ephemeris)
        SyncDetailsCard(
            body = stringResource(R.string.huawei_sync_details_body),
            subject = "Huawei sync details",
            appVersion = details.appVersion,
            details = details.lines,
            onShow = details.onShow,
            onDismiss = details.onDismiss,
        )
    },
)

/** The sync details card's state and actions: the lines while shown, the app's version for their first line. */
internal class HuaweiSyncDetails(
    val lines: List<String>? = null,
    val appVersion: String = "",
    val onShow: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@Composable
private fun HuaweiSyncCard(
    device: BleSensorDevice,
    sync: DeviceSyncUiState,
    refused: Boolean,
    onSync: () -> Unit,
    onAllowGrants: (Set<String>) -> Unit,
) {
    val syncingThis = sync.isSyncingDevice(device.id)
    OpenWatchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(text = stringResource(R.string.huawei_sync_body), style = MaterialTheme.typography.bodyMedium)
            val syncedAt = device.lastSyncedAt
            Text(
                text = if (syncedAt == null) {
                    stringResource(DeviceR.string.settings_watch_never_synced)
                } else {
                    stringResource(DeviceR.string.settings_watch_last_synced, formatDeviceTime(syncedAt))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            sync.lastFor(device.id)?.let { SyncOutcomeSummary(it, onAllowGrants) }
            // The band refused the kept key at its last session, in this process or an earlier one.
            val failure = sync.failureFor(device.id)?.toScreenError().resolve()
                ?: if (refused) stringResource(HuaweiDeviceR.string.huawei_sync_pair_again) else null
            failure?.let { message ->
                Text(text = message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            OpenWatchOutlinedButton(onClick = onSync, enabled = !syncingThis, modifier = Modifier.fillMaxWidth()) {
                if (syncingThis) {
                    CircularProgressIndicator(modifier = Modifier.size(ButtonIconSize), strokeWidth = ProgressStroke)
                    Spacer(modifier = Modifier.width(Spacing.sm))
                    Text(stringResource(R.string.huawei_syncing))
                } else {
                    Icon(imageVector = Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
                    Spacer(modifier = Modifier.width(Spacing.sm))
                    Text(stringResource(R.string.huawei_sync_now))
                }
            }
        }
    }
}

/** Finding the band: one button that starts the alert and stops it, and what the band does meanwhile. */
@Composable
private fun HuaweiFindButton(find: HuaweiFindState, onToggle: () -> Unit) {
    OpenWatchOutlinedButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Icon(
            imageVector = if (find.alerting) Icons.Outlined.Stop else Icons.Outlined.WifiTethering,
            contentDescription = null,
            modifier = Modifier.size(ButtonIconSize),
        )
        Spacer(modifier = Modifier.width(Spacing.sm))
        Text(stringResource(if (find.alerting) R.string.huawei_find_stop else R.string.huawei_find))
    }
    if (find.alerting || find.failed) {
        Text(
            text = stringResource(if (find.alerting) R.string.huawei_find_alerting else R.string.huawei_find_failed),
            style = MaterialTheme.typography.bodySmall,
            color = if (find.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

/** Sending a route to follow: the button, and how the last one went. */
@Composable
private fun HuaweiRouteButton(route: HuaweiRouteUiState, onSend: () -> Unit) {
    OpenWatchOutlinedButton(onClick = onSend, enabled = !route.sending, modifier = Modifier.fillMaxWidth()) {
        Icon(imageVector = Icons.Outlined.Route, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
        Spacer(modifier = Modifier.width(Spacing.sm))
        Text(stringResource(R.string.huawei_route_send))
    }
    val note = when {
        route.sending -> R.string.huawei_route_sending
        route.unreachable -> R.string.huawei_route_unreachable
        else -> when (route.sent) {
            HuaweiRouteSend.SENT -> R.string.huawei_route_sent
            HuaweiRouteSend.NOT_A_ROUTE -> R.string.huawei_route_not_a_route
            HuaweiRouteSend.REFUSED, HuaweiRouteSend.NO_ANSWER -> R.string.huawei_route_refused
            null -> null
        }
    } ?: return
    val failed = route.unreachable || (route.sent != null && route.sent != HuaweiRouteSend.SENT)
    Text(
        text = stringResource(note),
        style = MaterialTheme.typography.bodySmall,
        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
}

/** Sending songs to a watch with music of its own: the button, the song on its way, and how the last sending went. */
@Composable
private fun HuaweiMusicButton(music: HuaweiMusicUiState, onSend: () -> Unit) {
    OpenWatchOutlinedButton(onClick = onSend, enabled = music.sending == null, modifier = Modifier.fillMaxWidth()) {
        Icon(imageVector = Icons.Outlined.LibraryMusic, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
        Spacer(modifier = Modifier.width(Spacing.sm))
        Text(stringResource(R.string.huawei_music_send))
    }
    music.sending?.let { progress ->
        Text(
            stringResource(R.string.huawei_music_sending, progress.song, progress.of, progress.percent),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        return
    }
    val note = when {
        music.unreadable -> R.string.huawei_music_unreadable
        music.unreachable -> R.string.huawei_route_unreachable
        else -> when (music.sent) {
            HuaweiMusicSend.SENT -> R.string.huawei_music_sent
            HuaweiMusicSend.NOT_SUPPORTED -> R.string.huawei_music_not_supported
            HuaweiMusicSend.FULL -> R.string.huawei_music_full
            HuaweiMusicSend.REFUSED -> R.string.huawei_music_refused
            null -> null
        }
    } ?: return
    Text(
        text = stringResource(note),
        style = MaterialTheme.typography.bodySmall,
        color = if (music.sent == HuaweiMusicSend.SENT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
    )
}

/** The band's model and software, as it said at its last session, and whether it was charging. */
@Composable
private fun HuaweiBandCard(band: HuaweiBandRow) {
    if (band.model == null && band.software == null) return
    SectionHeader(stringResource(R.string.huawei_band_section))
    OpenWatchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            band.model?.let { Text(stringResource(R.string.huawei_band_model, it), style = MaterialTheme.typography.bodyMedium) }
            band.software?.let {
                Text(
                    stringResource(R.string.huawei_band_software, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (band.charging == true) {
                Text(
                    stringResource(R.string.huawei_band_charging),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Asks for the location all the time, which exists from Android 10; below it every location grant is. */
private fun androidx.activity.compose.ManagedActivityResultLauncher<String, Boolean>.askAllTime() {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
}

/** Location all the time: granted below Android 10, where every location grant is. */
private fun android.content.Context.hasBackgroundLocation(): Boolean =
    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
        checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

private val ButtonIconSize = 18.dp
private val ProgressStroke = 2.dp

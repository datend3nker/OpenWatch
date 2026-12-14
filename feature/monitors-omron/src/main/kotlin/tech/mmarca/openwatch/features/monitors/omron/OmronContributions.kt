package tech.mmarca.openwatch.features.monitors.omron

import androidx.compose.runtime.Composable
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.StringKey
import javax.inject.Inject
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncUiState
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.features.device.DevicePanelActions
import tech.mmarca.openwatch.features.device.DevicePanelContribution
import tech.mmarca.openwatch.features.watches.WatchDevicePanel

/** The Omron monitor's part of the device screen: its panel. */
class OmronMonitorPanel @Inject constructor() : DevicePanelContribution {
    @Composable
    override fun Panel(
        device: BleSensorDevice,
        sync: DeviceSyncUiState,
        actions: DevicePanelActions,
        content: @Composable (WatchDevicePanel) -> Unit,
    ) {
        OmronMonitorPanelRoute(
            device = device,
            sync = sync,
            onSync = actions.onSync,
            onAllowSyncGrants = actions.onAllowSyncGrants,
            content = content,
        )
    }
}

/** The Omron monitors' contribution to the generic screens, by the family's persisted name. */
@Module
@InstallIn(SingletonComponent::class)
internal interface OmronFeatureModule {
    @Binds
    @IntoMap
    @StringKey("OMRON")
    fun bindPanel(panel: OmronMonitorPanel): DevicePanelContribution
}

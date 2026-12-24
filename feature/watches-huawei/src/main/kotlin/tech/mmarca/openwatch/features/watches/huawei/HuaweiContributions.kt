package tech.mmarca.openwatch.features.watches.huawei

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.StringKey
import javax.inject.Inject
import tech.mmarca.openwatch.core.presentation.AppVersionName
import tech.mmarca.openwatch.core.presentation.ScreenError
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncUiState
import tech.mmarca.openwatch.devices.huawei.HuaweiLog
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardFailure
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardOutcome
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardStep
import tech.mmarca.openwatch.devices.huawei.HuaweiWatches
import tech.mmarca.openwatch.devices.huawei.OnboardHuaweiWatchUseCase
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.features.device.DevicePanelActions
import tech.mmarca.openwatch.features.device.DevicePanelContribution
import tech.mmarca.openwatch.features.device.WatchOnboardResult
import tech.mmarca.openwatch.features.device.WatchOnboarding
import tech.mmarca.openwatch.features.device.WatchPairingField
import tech.mmarca.openwatch.features.watches.WatchDevicePanel
import tech.mmarca.openwatch.features.watches.WatchOnboardNotice
import tech.mmarca.openwatch.features.watches.syncDetailsReport
import tech.mmarca.openwatch.navigation.HuaweiBandAlarms
import tech.mmarca.openwatch.navigation.HuaweiBandData
import tech.mmarca.openwatch.navigation.HuaweiBandFaces
import tech.mmarca.openwatch.navigation.HuaweiSettings
import tech.mmarca.openwatch.navigation.WatchNotifications
import tech.mmarca.openwatch.ui.theme.Spacing

/** The Huawei band's part of the device screen: its panel. */
class HuaweiDevicePanel @Inject constructor() : DevicePanelContribution {
    @Composable
    override fun Panel(
        device: BleSensorDevice,
        sync: DeviceSyncUiState,
        actions: DevicePanelActions,
        content: @Composable (WatchDevicePanel) -> Unit,
    ) {
        HuaweiWatchPanelRoute(
            device = device,
            sync = sync,
            onSync = actions.onSync,
            onAllowSyncGrants = actions.onAllowSyncGrants,
            onOpenData = { actions.host.navigate(HuaweiBandData(device.id)) },
            onOpenNotifications = { actions.host.navigate(WatchNotifications(device.id)) },
            onOpenAlarms = { actions.host.navigate(HuaweiBandAlarms(device.id)) },
            onOpenSettings = { actions.host.navigate(HuaweiSettings(device.id)) },
            onOpenFaces = { actions.host.navigate(HuaweiBandFaces(device.id)) },
            content = content,
        )
    }
}

/**
 * A Huawei band's pairing for the add-a-watch flow: the bond where its radio needs one, the band's
 * own handshake, the association. Its one field is the wearer's Huawei ID, for a band still tied
 * to it by the vendor's app: named, the band pairs without a reset.
 */
class HuaweiWatchOnboarding @Inject constructor(
    private val onboardHuaweiWatch: OnboardHuaweiWatchUseCase,
    @param:AppVersionName private val versionName: String,
) : WatchOnboarding {

    override val pairingField: WatchPairingField = WatchPairingField(
        label = R.string.huawei_pair_account_label,
        supporting = R.string.huawei_pair_account_hint,
        digitsOnly = true,
        maxLength = HuaweiWatches.ACCOUNT_MAX_LENGTH,
    )

    override suspend fun onboard(
        device: BleDiscoveredDevice,
        displayName: String,
        kind: BleDeviceKind,
        pairingInput: String,
        onStep: (Int) -> Unit,
    ): WatchOnboardResult {
        // What the log says from here on is this attempt's: a failure hands it over.
        val mark = HuaweiLog.mark()
        return when (val outcome = onboardHuaweiWatch(device, displayName, kind, account = pairingInput.ifEmpty { null }) { onStep(it.ordinal) }) {
            is HuaweiOnboardOutcome.Succeeded ->
                WatchOnboardResult.Paired(notice = if (outcome.associated) null else WatchOnboardNotice.NO_COMPANION)

            is HuaweiOnboardOutcome.Failed -> WatchOnboardResult.Failed(
                ScreenError.Text(outcome.reason.messageRes()),
                details = syncDetailsReport("Huawei pairing details", versionName, HuaweiLog.lines(since = mark)),
            )
        }
    }

    @Composable
    override fun Steps(step: Int?) = HuaweiPairSteps(step?.let(HuaweiOnboardStep.entries::getOrNull))
}

/** Why a pairing did not finish, as the wearer is told it, in the add sheet and on the band's screen. */
@StringRes
internal fun HuaweiOnboardFailure.messageRes(): Int = when (this) {
    HuaweiOnboardFailure.BOND_REFUSED -> R.string.huawei_pair_bond_refused
    HuaweiOnboardFailure.UNREACHABLE -> R.string.huawei_pair_unreachable
    HuaweiOnboardFailure.REFUSED -> R.string.huawei_pair_refused
    HuaweiOnboardFailure.BUSY -> R.string.huawei_pair_busy
}

/** The Huawei bands' contributions to the generic screens, by the family's persisted name. */
@Module
@InstallIn(SingletonComponent::class)
internal interface HuaweiFeatureModule {
    @Binds
    @IntoMap
    @StringKey("HUAWEI")
    fun bindPanel(panel: HuaweiDevicePanel): DevicePanelContribution

    @Binds
    @IntoMap
    @StringKey("HUAWEI")
    fun bindOnboarding(onboarding: HuaweiWatchOnboarding): WatchOnboarding
}

/** The pairing's steps, as a checklist. [step] is null before the first. */
@Composable
internal fun HuaweiPairSteps(step: HuaweiOnboardStep?) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(text = stringResource(R.string.huawei_pair_title), style = MaterialTheme.typography.labelLarge)
        Text(
            text = stringResource(R.string.huawei_pair_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.padding(top = Spacing.xs))
        val reached = step?.ordinal ?: -1
        for ((index, label) in listOf(
            R.string.huawei_step_bonding,
            R.string.huawei_step_connecting,
            R.string.huawei_step_pairing,
            R.string.huawei_step_reading,
            R.string.huawei_step_associating,
        ).withIndex()) {
            StepRow(stringResource(label), active = index == reached, done = index < reached)
        }
        Text(
            text = stringResource(R.string.huawei_step_associating_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.xxxl),
        )
    }
}

@Composable
private fun StepRow(label: String, active: Boolean, done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        when {
            active -> CircularProgressIndicator(modifier = Modifier.size(Spacing.lg), strokeWidth = ProgressStroke)
            done -> Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(StepIconSize),
                tint = MaterialTheme.colorScheme.primary,
            )
            else -> Icon(
                imageVector = Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                modifier = Modifier.size(StepIconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(Spacing.sm))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val ProgressStroke = 2.dp
private val StepIconSize = 18.dp

package tech.mmarca.openwatch.di

import com.google.common.truth.Truth.assertThat
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.AppStartupActors
import tech.mmarca.openwatch.devices.core.DeviceClassifier
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.measure.MeasurementSink
import tech.mmarca.openwatch.devices.core.pairing.CompanionPresenceObserver
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPort
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncController
import tech.mmarca.openwatch.devices.notifications.NotificationSink
import tech.mmarca.openwatch.features.device.DevicePanelContribution
import tech.mmarca.openwatch.features.device.DeviceScreenContribution
import tech.mmarca.openwatch.features.device.WatchOnboarding
import tech.mmarca.openwatch.healthconnect.HealthConnectGateway

/**
 * Builds the app's real Hilt graph on the JVM.
 *
 * Dagger already refuses a binding that is missing at compile time. What it cannot see is a
 * multibinding that is quietly short of one integration (an empty set is valid), or a
 * singleton whose construction throws; both surface here instead of on a phone.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class HiltGraphTest {

    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject lateinit var syncPorts: Set<@JvmSuppressWildcards DeviceSyncPort>
    @Inject lateinit var presenceObservers: Set<@JvmSuppressWildcards CompanionPresenceObserver>
    @Inject lateinit var notificationSinks: Set<@JvmSuppressWildcards NotificationSink>
    @Inject lateinit var syncController: DeviceSyncController
    @Inject lateinit var deviceClassifiers: List<@JvmSuppressWildcards DeviceClassifier>
    @Inject lateinit var families: Map<String, @JvmSuppressWildcards DeviceFamily>
    @Inject lateinit var healthConnect: HealthConnectGateway
    @Inject lateinit var startupActors: AppStartupActors
    @Inject lateinit var measurementSink: MeasurementSink
    @Inject lateinit var screens: Map<String, @JvmSuppressWildcards DeviceScreenContribution>
    @Inject lateinit var panels: Map<String, @JvmSuppressWildcards DevicePanelContribution>
    @Inject lateinit var onboardings: Map<String, @JvmSuppressWildcards WatchOnboarding>

    @Before
    fun inject() = hilt.inject()

    @Test
    fun `every integration contributes its sync port and its presence observer`() {
        // Garmin, Wear OS, the Omron monitors and the Huawei bands sync; the scale and the Garmin bridge watch for presence.
        assertThat(syncPorts.map { it::class.simpleName })
            .containsExactly("GarminWatchSyncService", "WearOsWatchSyncService", "OmronSyncService", "HuaweiSyncService")
        assertThat(presenceObservers.map { it::class.simpleName })
            .containsExactly("XiaomiScaleListener", "GarminNotificationBridge", "MeasurementCollector", "HuaweiLinkHub")
        // Each family that mirrors the phone's notifications, as its own module binds it into the
        // set the listener hands every message to.
        assertThat(notificationSinks.map { it::class.simpleName }).containsExactly("GarminNotificationBridge", "WearOsNotificationRelay", "HuaweiNotificationRelay")
        // Each family by its persisted name, whether the app or its own module binds it.
        assertThat(families.mapValues { it.value::class.simpleName })
            .containsExactly(
                "GARMIN", "GarminFamily",
                "WEAROS", "WearOsFamily",
                "XIAOMI", "XiaomiScaleFamily",
                "BLE_STANDARD", "StandardDeviceFamily",
                "OMRON", "OmronDeviceFamily",
                "HUAWEI", "HuaweiDeviceFamily",
                "LIBREPODS", "LibrePodsDeviceFamily",
            )
        // Each family's screens, by its persisted name, as its feature module binds them: a family
        // that binds none gets the generic device screen and panel (the standard devices).
        assertThat(screens.mapValues { it.value::class.simpleName }).containsExactly("XIAOMI", "XiaomiScaleScreen")
        assertThat(panels.mapValues { it.value::class.simpleName })
            .containsExactly("GARMIN", "GarminDevicePanel", "WEAROS", "WearOsDevicePanel", "OMRON", "OmronMonitorPanel", "HUAWEI", "HuaweiDevicePanel")
        assertThat(onboardings.mapValues { it.value::class.simpleName })
            .containsExactly("GARMIN", "GarminWatchOnboarding", "WEAROS", "WearOsWatchOnboarding", "HUAWEI", "HuaweiWatchOnboarding")
        // Order is the rule here: the first classifier that claims a device wins.
        assertThat(deviceClassifiers.map { it::class.simpleName })
            .containsExactly("GarminDeviceClassifier", "HuaweiDeviceClassifier", "WearOsDeviceClassifier").inOrder()
    }

    @Test
    fun `the singletons the app starts with can be built`() {
        assertThat(syncController.state.value.isSyncing).isFalse()
        // Every integration's actors and the app's own, contributed by their modules.
        assertThat(startupActors.names).containsExactly(
            "fasting events",
            "fasting plan",
            "garmin music",
            "garmin navigation",
            "garmin notifications",
            "garmin pruning",
            "huawei link",
            "omron reading watch",
            "openlink publisher",
            "pending measurements",
            "phone activity",
            "scale listener",
            "sync schedules",
            "wrist actions",
        ).inOrder()
        assertThat(healthConnect.declaredPermissions).isNotEmpty()
        assertThat(measurementSink.backlog.value).isEmpty()
    }
}

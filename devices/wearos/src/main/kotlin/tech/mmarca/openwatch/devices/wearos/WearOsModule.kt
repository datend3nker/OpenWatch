package tech.mmarca.openwatch.devices.wearos

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.StringKey
import javax.inject.Singleton
import tech.mmarca.openwatch.StartupActor
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffReadings
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort
import tech.mmarca.openwatch.devices.core.naps.NapCandidateObserver
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPort
import tech.mmarca.openwatch.devices.notifications.NotificationSink

/**
 * The Wear OS watch's bindings, installed by the app's graph from this module: its family by
 * its persisted name, its sync port, the link to the watch app, the relay of the phone's
 * notifications and the listener for the wrist's actions on them, and what it starts with the process. Its classifier is ranked against the other families' in the app's `DevicesModule`,
 * since the order is a rule across families.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class WearOsModule {

    // DeviceFamilies checks the key against the family's id.
    @Binds
    @IntoMap
    @StringKey("WEAROS")
    abstract fun bindWearOsFamily(impl: WearOsFamily): DeviceFamily

    // One port per integration; the composite hands each device to the one that claims it.
    @Binds
    @IntoSet
    abstract fun bindWearOsSyncPort(impl: WearOsWatchSyncService): DeviceSyncPort

    // The cuff readings the wearer typed in, for the comparison with the watch's pulse-wave windows; any monitor's come beside them.
    @Binds
    @IntoSet
    abstract fun bindManualCuffReadings(impl: ManualCuffReadings): CuffReadingSource

    @Binds
    @Singleton
    abstract fun bindWearOsNodePort(impl: BluetoothWearOsNodePort): WearOsNodePort

    // One sink per family that mirrors the phone's notifications; the listener hands each its own copy.
    @Binds
    @IntoSet
    abstract fun bindWearOsNotificationSink(impl: WearOsNotificationRelay): NotificationSink

    // The panel's per-watch switch is the relay's own state.
    @Binds
    abstract fun bindWearOsNotificationSwitch(impl: WearOsNotificationRelay): WearOsNotificationSwitch

    // What the relay sent each watch, which the wrist's requests are checked against.
    @Binds
    abstract fun bindWearOsRelayedNotifications(impl: WearOsNotificationRelay): WearOsRelayedNotifications
    // The watch app records a workout for an app on the phone; the link host asks each port bound here.
    @Binds
    @IntoSet
    abstract fun bindWearOsRecordedWorkouts(impl: WearOsRecordedWorkouts): RecordedWorkoutPort

    // The debug record of the nap candidates hears each candidate's state from the store.
    @Binds
    @IntoSet
    abstract fun bindNapCandidateLog(impl: NapCandidateLog): NapCandidateObserver

    companion object {
        @Provides
        @IntoSet
        fun provideWearOsPhoneActivityAtStart(activity: WearOsPhoneActivity) =
            // Tells the watches when the phone is unlocked, so they end a sleep hold they started.
            StartupActor("phone activity", activity::start)

        @Provides
        @IntoSet
        fun provideWearOsFastingAtStart(fasting: WearOsFastingSync) =
            // A plan a connected app shares reaches the watches at once, not at their next sync.
            StartupActor("fasting plan", fasting::start)

        @Provides
        @IntoSet
        fun provideWearOsWristListenerAtStart(actor: WearOsWristListenerActor) =
            // Opens the phone's listener for the wrist's actions while a watch is switched on for notifications.
            StartupActor("wrist actions", actor::start)
    }
}

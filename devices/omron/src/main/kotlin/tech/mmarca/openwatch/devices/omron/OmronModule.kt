package tech.mmarca.openwatch.devices.omron

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.StringKey
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.StartupActor
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.measure.MeasurementRecords
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPort

/**
 * The Omron family's bindings, installed by the app's graph from this module: its family and
 * its readings' mapping, both by its persisted name, its sync, its radio, the scan that hears a
 * new reading and what sets that scan up with the process.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class OmronModule {

    // DeviceFamilies checks the key against the family's id.
    @Binds
    @IntoMap
    @StringKey("OMRON")
    abstract fun bindOmronDeviceFamily(impl: OmronDeviceFamily): DeviceFamily

    // The readings the watch's pulse-wave pairing compares with its windows.
    @Binds
    @IntoSet
    abstract fun bindOmronCuffReadings(impl: OmronCuffReadings): tech.mmarca.openwatch.data.repository.contract.CuffReadingSource

    // What the measurement sink reads this family's kept readings back through.
    @Binds
    @IntoMap
    @StringKey("OMRON")
    abstract fun bindOmronMeasurementRecords(impl: OmronMeasurementRecords): MeasurementRecords

    @Binds
    @IntoSet
    abstract fun bindOmronSyncPort(impl: OmronSyncService): DeviceSyncPort

    @Binds
    @Singleton
    abstract fun bindOmronRadio(impl: GattOmronRadio): OmronRadio

    @Binds
    @Singleton
    abstract fun bindOmronReadingScan(impl: SystemOmronReadingScan): OmronReadingScan

    companion object {
        @Provides
        @IntoSet
        fun provideReadingWatchAtStart(
            watch: OmronReadingWatch,
            dispatchers: DispatcherProvider,
            @ApplicationScope scope: CoroutineScope,
        ) =
            // A reboot or Bluetooth going off drops the scan. Off the main thread: it reads the devices' state.
            StartupActor("omron reading watch") { scope.launch(dispatchers.io) { watch.listen() } }
    }
}

package tech.mmarca.openwatch.devices.librepods

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.StringKey
import tech.mmarca.openwatch.devices.core.DeviceFamily

/** The LibrePods family's bindings, installed by the app's graph from this module: its family, by its persisted name. */
@Module
@InstallIn(SingletonComponent::class)
abstract class LibrePodsModule {

    // DeviceFamilies checks the key against the family's id.
    @Binds
    @IntoMap
    @StringKey("LIBREPODS")
    abstract fun bindLibrePodsDeviceFamily(impl: LibrePodsDeviceFamily): DeviceFamily

    @Binds
    abstract fun bindLibrePodsApp(impl: InstalledLibrePodsApp): LibrePodsApp
}

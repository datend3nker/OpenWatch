package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import dagger.multibindings.StringKey
import java.io.File
import javax.inject.Singleton
import tech.mmarca.openwatch.StartupActor
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.pairing.CompanionPresenceObserver
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPort
import tech.mmarca.openwatch.devices.notifications.NotificationSink

/** The Huawei family's bindings, installed by the app's graph from this module: its family, its sync, its radio and the link it holds open. */
@Module
@InstallIn(SingletonComponent::class)
abstract class HuaweiModule {

    // DeviceFamilies checks the key against the family's id.
    @Binds
    @IntoMap
    @StringKey("HUAWEI")
    abstract fun bindHuaweiDeviceFamily(impl: HuaweiDeviceFamily): DeviceFamily

    @Binds
    @IntoSet
    abstract fun bindHuaweiSyncPort(impl: HuaweiSyncService): DeviceSyncPort

    @Binds
    @Singleton
    abstract fun bindHuaweiRadio(impl: AndroidHuaweiRadio): HuaweiRadio

    // Android saying a band is near has a dropped link dialled again at once.
    @Binds
    @IntoSet
    abstract fun bindHuaweiPresence(impl: HuaweiLinkHub): CompanionPresenceObserver

    // What answers a band's own messages on a held link besides the battery and the phone's questions.
    @Multibinds
    abstract fun huaweiBandListeners(): Set<HuaweiBandListener>

    @Binds
    @IntoSet
    abstract fun bindHuaweiNotificationSink(impl: HuaweiNotificationRelay): NotificationSink

    @Binds
    @IntoSet
    abstract fun bindHuaweiNotificationAnswers(impl: HuaweiNotificationRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiPhoneControls(impl: HuaweiPhoneControlsListener): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiWeather(impl: HuaweiWeatherRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiSettings(impl: HuaweiSettingsService): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiCalendar(impl: HuaweiCalendarRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiCamera(impl: HuaweiCameraRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiGps(impl: HuaweiGpsRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiZones(impl: HuaweiZoneRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiQuickReplies(impl: HuaweiQuickRepliesRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiAppIcons(impl: HuaweiAppIconRelay): HuaweiBandListener

    @Binds
    @IntoSet
    abstract fun bindHuaweiEphemeris(impl: HuaweiEphemerisRelay): HuaweiBandListener

    @Binds
    @Singleton
    abstract fun bindHuaweiAppIconSource(impl: AndroidHuaweiAppIconSource): HuaweiAppIconSource

    @Binds
    @Singleton
    abstract fun bindHuaweiPictures(impl: AndroidHuaweiPictures): HuaweiPictures

    @Binds
    @Singleton
    abstract fun bindHuaweiBridgeSatellites(impl: AndroidHuaweiBridgeSatellites): HuaweiBridgeSatellites

    @Binds
    @Singleton
    abstract fun bindHuaweiGpsDriver(impl: HuaweiGpsServiceDriver): HuaweiGpsDriver

    @Binds
    @Singleton
    abstract fun bindHuaweiPhonePosition(impl: AndroidHuaweiPhonePosition): HuaweiPhonePosition

    companion object {
        @Provides
        @IntoSet
        fun provideLinkAtStart(hub: HuaweiLinkHub, @ApplicationContext context: Context) = StartupActor("huawei link") {
            // First, so the lines of the dial that follows are kept: in the app's own storage, out of Android's backup.
            HuaweiLog.keepIn(File(context.noBackupFilesDir, HUAWEI_LOG_FILE))
            hub.start()
        }

        private const val HUAWEI_LOG_FILE = "huawei-log.txt"
    }
}

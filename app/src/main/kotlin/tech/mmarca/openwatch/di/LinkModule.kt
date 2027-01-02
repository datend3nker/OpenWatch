package tech.mmarca.openwatch.di

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openlink.host.OpenLinkCallerResolver
import tech.mmarca.openlink.host.OpenLinkHost
import tech.mmarca.openlink.host.OpenLinkHostCore
import tech.mmarca.openlink.host.OpenLinkTrustStore
import tech.mmarca.openlink.host.SharedPreferencesTrustStorage
import tech.mmarca.openwatch.MainActivity
import tech.mmarca.openwatch.StartupActor
import tech.mmarca.openwatch.core.geo.SharedElevationTiles
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.devices.core.SharedDayFigures
import tech.mmarca.openwatch.devices.core.SharedDrinkSizes
import tech.mmarca.openwatch.devices.core.SharedFasting
import tech.mmarca.openwatch.devices.core.SharedGoals
import tech.mmarca.openwatch.devices.core.SharedPlans
import tech.mmarca.openwatch.devices.core.SharedSleepNights
import tech.mmarca.openwatch.domain.preferences.SharedUnits
import tech.mmarca.openwatch.link.LinkDayFiguresStore
import tech.mmarca.openwatch.link.AppLabelResolver
import tech.mmarca.openwatch.link.ConnectedAppsIntent
import tech.mmarca.openwatch.link.FirstPartyApps
import tech.mmarca.openwatch.link.LinkFastingStore
import tech.mmarca.openwatch.link.InstalledApps
import tech.mmarca.openwatch.link.LinkElevationTiles
import tech.mmarca.openwatch.link.LinkSettingsStore
import tech.mmarca.openwatch.link.LinkPlansStore
import tech.mmarca.openwatch.link.LinkSleepNightsStore
import tech.mmarca.openwatch.link.LinkSharedUnits
import tech.mmarca.openwatch.link.SystemInstalledApps
import tech.mmarca.openwatch.link.OpenWatchLinkCapabilities
import tech.mmarca.openwatch.link.OpenWatchLinkPublisher
import tech.mmarca.openwatch.link.SystemAppLabelResolver

/** The OpenLink host: the trust rules, the binder, and what OpenWatch offers through it. */
@Module
@InstallIn(SingletonComponent::class)
object LinkModule {
    /** OpenLink clients hear about device and profile changes while they are bound. */
    @Provides
    @IntoSet
    fun provideLinkPublisherAtStart(publisher: OpenWatchLinkPublisher) = StartupActor("openlink publisher", publisher::start)


    /** The daily goals the connected apps share, as a watch's sync and card read and set them. */
    @Provides
    fun provideSharedGoals(store: LinkSettingsStore): SharedGoals = store

    /** The workout plans a connected app (OpenVitals) shares, which a watch's sync hands to the watch. */
    @Provides
    fun provideSharedPlans(store: LinkPlansStore): SharedPlans = store

    @Provides
    fun provideSharedSleepNights(store: LinkSleepNightsStore): SharedSleepNights = store

    @Provides
    fun provideSharedDayFigures(store: LinkDayFiguresStore): SharedDayFigures = store

    /** The fasting plan a connected app shares and what the watches report back. */
    @Provides
    fun provideSharedFasting(store: LinkFastingStore): SharedFasting = store

    /** Events a watch reported before the process ended go to the host again. */
    @Provides
    @IntoSet
    fun provideFastingEventsAtStart(
        store: dagger.Lazy<LinkFastingStore>,
        @ApplicationScope scope: CoroutineScope,
        dispatchers: DispatcherProvider,
    ) = StartupActor("fasting events") { scope.launch(dispatchers.io) { store.get().restore() } }

    /** The quick drink sizes a connected app (OpenVitals) shares, which a Garmin watch's hydration widget lists. */
    @Provides
    fun provideSharedDrinkSizes(store: LinkSettingsStore): SharedDrinkSizes = store

    /** The elevation tiles a connected app (OpenVitals) hands over, which the activity import corrects altitudes with. */
    @Provides
    fun provideSharedElevationTiles(tiles: LinkElevationTiles): SharedElevationTiles = tiles

    /** The units a connected app (OpenVitals) decides, which OpenWatch's own give way to. */
    @Provides
    fun provideSharedUnits(units: LinkSharedUnits): SharedUnits = units

    @Provides
    @Singleton
    fun provideInstalledApps(@ApplicationContext context: Context): InstalledApps = SystemInstalledApps(context)

    @Provides
    @Singleton
    fun provideFirstPartyApps(@ApplicationContext context: Context): FirstPartyApps = FirstPartyApps.from(context)

    /**
     * The Connected apps screen, which a consent request and the streaming notification open:
     * the app's own activity with the consent action, one pending intent per request code.
     */
    @Provides
    fun provideConnectedAppsIntent(@ApplicationContext context: Context): ConnectedAppsIntent =
        ConnectedAppsIntent { requestCode ->
            PendingIntent.getActivity(
                context,
                requestCode,
                Intent(context, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_OPENLINK_CONSENT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

    @Provides
    fun provideAppLabelResolver(@ApplicationContext context: Context): AppLabelResolver = SystemAppLabelResolver(context)

    @Provides
    @Singleton
    fun provideOpenLinkHostCore(@ApplicationContext context: Context, firstParty: FirstPartyApps): OpenLinkHostCore = OpenLinkHostCore(
        store = OpenLinkTrustStore(SharedPreferencesTrustStorage.create(context)),
        knownClients = firstParty.knownClients,
    )

    @Provides
    @Singleton
    fun provideOpenLinkHost(
        @ApplicationContext context: Context,
        core: OpenLinkHostCore,
        capabilities: OpenWatchLinkCapabilities,
        connectedApps: ConnectedAppsIntent,
    ): OpenLinkHost = OpenLinkHost(
        core = core,
        resolver = OpenLinkCallerResolver(context),
        capabilities = capabilities,
        consentIntent = { packageName -> connectedApps.pendingIntent(packageName.hashCode()) },
    )
}

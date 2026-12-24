# AGENTS.md

The implementation guide for anyone, agent or person, working in this repository.

## What this is

OpenWatch is the devices half of OpenVitals: the Wear OS watch app (`:wear`), the
phone-to-watch link (`:wearlink`), and a phone app (`:app`) that pairs Garmin, Huawei and Wear OS
watches, a Xiaomi S400 scale, Omron blood pressure monitors and devices of the Bluetooth
standard health profiles (a heart rate strap), writes what they record to Health Connect, and manages them. OpenVitals is the dashboard. The two share no code at run time; this repository's
device code was copied from OpenVitals 2.16.0 and adapted at a few seams
(`docs/engineering/architecture.md` lists them).

Health Connect's data origin is the writing app's package, so a record OpenVitals wrote
cannot be edited here, nor the reverse. Both apps may be installed side by side.

## Map

- `app/src/main/kotlin/tech/mmarca/openwatch/` — the shell: the application, the activities,
  the navigation, the Hilt root (`docs/engineering/architecture.md`, Phone modules).
  - `features/home/HomeRoute.kt` — Home's route, which fills Home's slots with each family's
    section; every screen is a module under `feature/` (below).
  - `data/repository` — what joins a device family's own contract to `:core:data`: the Garmin
    and scale tables over their DAOs, the Garmin and Wear OS preferences over
    `OpenWatchPreferences`.
  - `di/` — the Hilt modules. `DevicesModule` binds what every family shares and the rules
    across families (the classifiers' order); each family binds itself in its own module.
    The device layer itself is the modules under `devices/` (below); the app holds none of it.
- `feature/healthconnect` (`:feature:healthconnect`) — the Health Connect setup screen and the
  health data list, which the app's rationale activity shows. A screen module: it names no device
  family and not the app; what only the app has (its activities) comes in as a callback.
- `feature/connectedapps` (`:feature:connectedapps`) — the apps that use OpenWatch over OpenLink: allow, block, the switches per capability, forget. It depends on `:link-host`.
- `feature/settings` (`:feature:settings`) — Settings and the body profile, with its exchange with OpenVitals over OpenLink (`:link-host`). The version name comes in through Hilt (`@AppVersionName`).
- `feature/home` (`:feature:home`) — Home's frame: a slot for each family's section, which the app's `features/home/HomeRoute` fills, Health Connect's and Settings' rows, and the empty side of the list-detail layout.
- `feature/device` (`:feature:device`) — the screens every device family shares, which name none: the device route and the device screen with the generic panel, Home's watch list with the add-a-watch flow and its "Other devices" section with the app's own add flow, a sync's summary, the phone's notifications on the watch (the apps that send, which every watch's panel opens), and the contributions a family's screens plug in through (`features/device/DeviceContributions.kt`). Its test fixture is `routeHandle()`, a route's SavedStateHandle for a ViewModel test.
- `feature/watches-wearos` (`:feature:watches-wearos`) — the Wear OS watch's screens: its panel in the device screen and its pairing in the add-a-watch flow, bound under the family's name (`WearOsFeatureModule`). It depends on `:devices:wearos` and `:feature:device`.
- `feature/monitors-omron` (`:feature:monitors-omron`) — the Omron blood pressure monitors' screens: their panel in the device screen (the sync, the monitor's last readings with what it flagged on each and why one was not written, the import of the readings from before it was added, and the switch for the sync a reading starts), bound under the family's name (`OmronFeatureModule`). It depends on `:devices:omron` and `:feature:device`.
- `feature/scales-xiaomi` (`:feature:scales-xiaomi`) — the S400 scale's screens: Home's scale section with its add flow, and the scale's own destination, bound under the family's name (`XiaomiScaleFeatureModule`). It depends on `:devices:xiaomi` and `:feature:device`.
- `feature/watches-huawei` (`:feature:watches-huawei`) — the Huawei bands' screens: their panel in the device screen and their pairing in the add-a-watch flow (`HuaweiFeatureModule`), the screens the panel opens (the data, the alarms, the settings, the watch faces), whose routes it declares, and the camera screen (`BandCameraActivity`, declared in the app's manifest). It depends on `:devices:huawei` and `:feature:device`.
- `feature/watches-garmin` (`:feature:watches-garmin`) — the Garmin watches' screens: their panel in the device screen and their pairing in the add-a-watch flow, bound under the family's name (`GarminFeatureModule`), and the screens the panel opens (the data, the alarms, the settings tree, the point), whose routes it declares; the notifications' apps are `:feature:device`'s. It depends on `:devices:garmin` and `:feature:device`.
- `core/model` (`:core:model`) and `core/fit` (`:core:fit`) — pure Kotlin on the JDK, with
  the app's package names: `domain/model`, `domain/preferences` and `core/geo` (coordinate
  parsing, and the SRTM elevation tiles as OpenVitals reads them) in the first, the
  FIT codec `core/fit` in the second. The unit-system provider that reads the platform's locale
  data is the app's (`core/presentation/LocaleUnitSystemProvider`). `:core:model` also holds the
  plain values the device protocols read from the platform sources (`WeatherSnapshot`,
  `NotificationMsg`), `runSuspendCatching`, the injected `DispatcherProvider` and the
  `@ApplicationScope` qualifier, and the two AES modes Android does not ship, which the device
  protocols seal and open their frames with (`core/crypto`: `AesCcm`, `AesCmac`). Its test fixture is `MainDispatcherRule`, which every screen's
  state holder tests run under.
- `core/devices-api` (`:core:devices-api`) — the device contracts in `devices/core`, pure
  Kotlin: `DeviceFamily` and `DeviceFamilies`, `DeviceFeature`, live readings, the classifiers,
  `BleUuids`, `WatchPairingPort`, `CompanionPresenceObserver`, the sync port and its outcome and
  failure types, the auto-sync interval, `SyncWakeLock`, the record id salt, and the registry as
  a device sees it (`data/repository/contract/DeviceRegistry`, which `BleDeviceRepository`
  implements). Its test fixtures are the shared fakes (`FakeDeviceSyncPort`, `FakeWatchPairing`,
  `FakeDeviceFamily`, `FakeDeviceRegistry`).
- `devices/core` (`:devices:core`) — the platform half every device family shares, an Android
  library in `devices/core`'s packages: the radio lease, `DeviceLog`, the GATT link (`GattLink`:
  the dial and its redial, the MTU, discovery, notifications, writes) and the BLE scanner
  (`BleScanner`), companion pairing and its service (`OpenWatchCompanionDeviceService`, in the
  module's manifest), and the sync controller, its schedule, worker, budget and wake lock; and
  the phone's sources a watch relays, each in its own package: the notification listener, its
  filter and the wrist actions every family carries out on the phone (`devices/notifications`,
  with `WatchNotificationPrefsStore`), the media sessions
  (`devices/media`), the weather broadcasts (`devices/weather`), the phone's ringing for a watch
  that looks for it (`devices/core/findphone`) and the CoMaps guidance feed
  (`comaps`); the BLE discovery scan the add-a-device flows share (`sensors/ble`); the FIT activity file import (`activityimport`) and the app's foreground gate
  (`core/performance/AppForegroundGate`). Its test fixtures are `FakeSharedPreferences`,
  `testSeal()` and `activityimport/FitTestFiles`, which the device modules' tests and the app's
  share.
- `devices/garmin` (`:devices:garmin`) — the Garmin watches' platform half, a device module: the
  GATT client over `GattLink`, the radio, notification and settings links, the relays, the
  stores, the file import into Health Connect, the onboarding, the family, and `GarminModule`, which binds its family, sync port,
  radio, notification bridge and stores. Its tables' contracts (`GarminWellnessRepository`,
  `GarminSleepMinuteRepository`) and its one preference (`GarminActivityPreferences`) are its
  own; the app implements them.
- `devices/wearos` (`:devices:wearos`) — the phone side of the watch app, a device module: the
  RFCOMM link and its session cache, the series sync and its Health Connect mapping, the
  relay of the phone's notifications to the watches switched on for them and the phone's own
  RFCOMM listener for the wrist's actions on them, the onboarding, the family, the link states'
  strings, and `WearOsModule`, which binds its family, sync port, node port, notification sink
  and startup actors. The preferences it reads are its own contract
  (`WearOsSyncPreferences`); `OpenWatchPreferences` implements it.
- `devices/xiaomi` (`:devices:xiaomi`) — the S400 scale's platform half, a device module: the
  scan, the receiver and the listening service (in its manifest), the listener and its worker,
  the store, the pipeline to Room and Health Connect, the strings its notification shows, and
  `XiaomiScaleModule`, which binds its family, ports and store. The weigh-in table's contract
  (`ScaleWeighInRepository`) is its own; the app implements it over `:core:data`'s DAO.
- `core/data` (`:core:data`) — what the phone keeps: the Room database (`data/local`, its
  schemas in `core/data/schemas`), the registry (`BleDeviceRepository`), the per-device state,
  `OpenWatchPreferences` and the body profile. It depends on no device family. Its test
  fixtures are the registry and the body profile in memory (`FakeDeviceDao`,
  `testDeviceRepository()`, `FakeBodyProfilePreferences`).
- `core/ui` (`:core:ui`) — what every screen shares: the theme and the shared components
  (`ui/theme`, `ui/components`), the formatters and `ScreenError` (`core/presentation`) and the
  OS permission checks (`core/permissions`). It knows no device family.
- `core/health` (`:core:health`) — Health Connect as the app reaches it, in `healthconnect/`:
  `HealthConnectGateway`, the one class that touches the client, `ActivityRecordWriter`, the
  activity write path copied from OpenVitals, the sync gate, the intents and
  `HealthDataCatalog`; and in `data/repository` the record sink `ImportedRecordRepository` and
  `ActivityWriteRepository`. It implements `:core:health-api`.
- `core/health-api` (`:core:health-api`) — how the devices talk to Health Connect, as
  contracts: the record sink `HealthRecordStore` and its write helpers (`ImportedRecordWrites`),
  the strict reads `HealthConnectReads`, the paused-sync exception and the rate-limit check. An
  Android library, since the records are Health Connect's types. Its test fixture is
  `FakeHealthRecordStore`. The gateway and `ImportedRecordRepository` implement it in `:core:health`.
- `devices/garmin/protocol` (`:devices:garmin:protocol`) — the Garmin protocol, pure Kotlin with
  `explicitApi()` and the app's package names: bytes, COBS, GFDI, protobuf, the multi-link
  transport, the session, file sync, the uploads and the FIT wellness decoder. Its test
  fixtures hold the FIT test bytes the app's import tests use.
- `devices/xiaomi/protocol` (`:devices:xiaomi:protocol`) — the S400 scale's codec, the same
  way: MiBeacon v5 framing, decryption under the bind key, the weigh-in object, the scan filters.
- `devices/ble-standard` (`:devices:ble-standard`, package `devices/blestandard`) — the devices
  of the Bluetooth standard health profiles as one family, `BLE_STANDARD`: a sensor (a heart rate
  strap, a bike's speed and cadence sensor, a power meter, a running foot pod: `LiveProfile`),
  a blood pressure monitor, a weight scale and a glucose meter.
  Its pairing for the app's add flow (a sensor's profiles looked up once, under the `PROBE`
  lease), its link over `GattLink`, its live stream (`LiveSensorStream`, one link per sensor for
  all its profiles; only a strap's heart rate goes to Health Connect, as
  `LIVE_HEART_RATE_WRITTEN`) and the Health Connect mapping of what it pushes through the
  `MeasurementSink`; `BleStandardModule` binds it.
  Its bytes are `:devices:ble-standard:protocol`, pure Kotlin: the measurement characteristics
  as the specifications lay them out, the rates a crank's and a wheel's counts make
  (`CrankCadence`, `WheelTravel`), and the payloads it keeps a measurement in.
- `devices/omron` (`:devices:omron`) — the Omron blood pressure monitors of the secure session
  as one family, `OMRON`: its pairing for the app's add flow (the session's own key exchange,
  while the monitor says it is in pairing mode; no association, and no Android bond: the monitor
  refuses its pairing on a link the phone secured, so one made elsewhere is removed first), its link over
  `GattLink` (`OmronRadio`), its sync (`OmronSyncService`: the memory read whole, the clock set
  when it is off, the readings taken since the last one handed to the `MeasurementSink`), the
  watch that has a reading the monitor takes start that sync (`OmronReadingWatch`: a
  `PendingIntent` scan on the count in the monitor's advertisement, its receiver in the module's
  manifest, the worker that sets the scan up again), the import of what a monitor held before
  it was added, when asked for (`OmronEarlierReadings`), the Health Connect mapping of a
  reading, and what it keeps per monitor in the device's state (`OmronStore`: the session key,
  sealed, the number of the last reading taken, the advertisement's count as accounted for,
  whether its readings start a sync, and the memory as last read, each reading with its flags
  and what became of it); `OmronModule` binds it.
- `devices/omron/protocol` (`:devices:omron:protocol`, package `devices/omron`) — the Omron
  blood pressure monitors' protocol, pure Kotlin with `explicitApi()`: the advertisement's
  status, its count of readings and the scan filters that hear it move, the secure session (the ECDH pairing and the key it leaves, the AES-CCM frames), the
  memory protocol those frames carry, a session from the token to the close over a transport
  port, the stored reading, the clock record and the model catalog (one entry: HEM-7188T1,
  the X2+ Connect and M2+ Connect). Ported from hass-omron (MIT, the module's `NOTICE`).
- `devices/librepods` (`:devices:librepods`) — AirPods and Beats through LibrePods as one family,
  `LIBREPODS`: no link of its own. Its pairing for the app's add flow takes a bond Android holds
  that lists the service LibrePods reaches the earbuds on (`LibrePods.ACCESSORY_SERVICE`), once
  LibrePods is installed, and makes no bond and no association; `LibrePodsHeartRate` reads the heart rate LibrePods
  writes back from Health Connect every ten seconds while someone collects it, a live reading
  each, keeps and writes nothing, and the family marks it `LIVE_HEART_RATE_STORED`, which OpenLink
  sends as the device's `storedLiveSampleTypes`; `LibrePodsModule` binds it.
- `devices/huawei` (`:devices:huawei`) — the Huawei and Honor bands and watches of Huawei's own
  protocol as one family, `HUAWEI`: its link (`AndroidHuaweiRadio`: a secure RFCOMM socket to the
  band's serial channel, or its GATT service over `GattLink`, under the radio lease), the pairing
  (`OnboardHuaweiWatchUseCase`: the bond where Classic needs one, the band's own handshake, the
  setup the band waits for, the association), the link held while the band is near
  (`HuaweiLinkHub`, `HuaweiHeldLinks`, `HuaweiBandResponder` and the `HuaweiBandListener`s:
  notifications, music, find phone, weather, settings, calendar, camera, GPS), the sync
  (`HuaweiSyncService`: day minutes, sleep, stress, the dictionary, workouts), the screens'
  services (alarms, find band, watch faces, settings), what it keeps per band (`HuaweiStore`: the
  key sealed, the capabilities, cursors, switches and choices) and `HuaweiGpsService`, the
  second foreground service; `HuaweiModule` binds it.
- `devices/huawei/protocol` (`:devices:huawei:protocol`, package `devices/huawei`) — Huawei's
  protocol, pure Kotlin with `explicitApi()`: frames and TLVs, the ciphers, the link and its
  handshakes (plain, HiChain Lite, HiChain), the capabilities, and a file per service (fitness,
  files down and up, sleep, stress, P2P and its dictionary, workouts, notifications, weather,
  alarms, settings, watch faces, calendar, camera, GPS, DataSync). Ported code
  (AGPL-3.0, the module's `NOTICE`); `FakeHuaweiBand` and its fixtures simulate a band.
- `link-host` (`:link-host`, package `link`) — the OpenLink host: the exported
  `OpenWatchLinkService` (in its manifest), the capabilities, the first-party list, the
  streaming notification and the elevation tiles OpenVitals hands over (`LinkElevationTiles`,
  which the Garmin activity import corrects altitudes with). The app's `di/LinkModule` builds the trust store and the binder.
- `health-calculations/` — a git submodule and composite build, like `openlink/`: the health
  calculations OpenWatch and OpenVitals share (the Wear OS night and resting heart rate, body
  composition, workout and walking energy, the watch's HRV and respiratory rate from the raw
  PPG, the floors credit) and the models they read, as plain Kotlin under
  `tech.mmarca.healthcalculations`. `:core:model` (and through it `:app`), `:wearlink` (its
  `WorkoutMetrics`, the workout figures both apps show), `:wear` and `:wear:recording-core`
  depend on it; its own `AGENTS.md` holds its rules.
- `wear/` — the watch app, no DI. `wear/recording-core/` — its pure core (`:wear:recording-core`):
  what the recorders decide and compute, with the watch app's packages, pure JVM. `wearlink/` —
  the protocol and a workout's figures (`WorkoutMetrics`, over health-calculations), pure JVM.
  - `wear/.../wear/sources` — what a recorder reads a measurement from, as contracts
    (`HeartRateSource`, `HrvWindowSource`, `SpotSource`), whoever serves it.
  - `wear/.../wear/vendor/<name>` — what only one watch vendor has: `vendor/samsung` (the Samsung
    Health Platform's client, Samsung's raw PPG sensor), `vendor/google` (the Pixel Watch's skin
    temperature sensor). Each hands back contracts of `sources`.
- `build-logic/` — the convention plugins (SDK levels, signing, build types, lint, locking) the
  modules apply by id; an included build.

## Invariants

Do not break these without an explicit decision.

- **No `INTERNET` permission.** The manifest removes `INTERNET`, `ACCESS_NETWORK_STATE` and
  `ACCESS_WIFI_STATE`. Never add a dependency that needs a socket.
- **The watch app is offline too.** Its manifest removes the same three network permissions.
  It reads the raw Android sensors; Health Services and the Samsung Health Sensor SDK are not
  dependencies, and the SDK's `.aar` never enters the repository or a build. The one Samsung
  source is the clean-room Binder client in `wear/.../vendor/samsung/`, opt-in and offered only on a
  watch that has the Samsung Health Platform. Why, and what
  a Samsung source would have to respect: `docs/engineering/samsung-health-and-privacy.md`.
- **Three foreground services, each for a device's moment.** The 45-second `ScaleListeningService`
  (someone stepped on the scale) and `HuaweiGpsService` (a Huawei band's workout asked for the
  phone's GPS, the band's switch on; the owner's decision, 2026-12-18) are the only services the
  app starts without a tap. The third is `PhoneRecordingService` (`:link-host`, type location):
  it runs only during a training another app started over OpenLink (`RECORD`), with location
  granted, for the user's switches: "Phone records when the watch is out of reach" (only after the
  watch was out of reach for two minutes, until it is back) and "Phone GPS for watch trainings"
  (for the training's length, when the app asked for the phone's GPS). It stops with the training;
  it keeps positions in memory only, and both users share the one service
  (`SharedPhoneLocation`). The watch never depends on the phone's positions: its own GPS comes back
  when they stop. A watch sync runs with no foreground
  service; its process-priority story is the companion association. One job is expedited: the
  sync a device announced (`WatchAutoSyncScheduler.syncAnnounced`), on Android 12 and later,
  where that is no foreground service; every other job is a plain one.
- **One BLE radio, leased per address.** Everything that opens a BLE link takes a lease from
  `devices/core/RadioLease.kt` (`:devices:core`) under one of its owner tags: `SYNC`, `FIND`,
  `SETTINGS`, `NOTIFICATIONS`, `PROBE`, `LIVE`. A scan opens no link and takes no lease. A new GATT device opens
  its link through `GattLink`, never its own `connectGatt`.
- **One companion device service.** `OpenWatchCompanionDeviceService` is the primary one; it
  fans out to every `CompanionPresenceObserver` bound `@IntoSet`, by `DevicesModule` or a
  family's own Hilt module.
- **Health Connect is reached through `HealthConnectGateway` only.** A device takes the
  contracts of `:core:health-api`, never the gateway: it reads through `HealthConnectReads` and
  every device write goes through the record sink, `ImportedRecordRepository.insertImportedRecords`, with a deterministic
  `clientRecordId`, so a re-sync upserts; the gateway's reads throw on failure, they never
  return an empty answer that would pass for "no data". There is no rate-limit backoff: the
  devices issue a handful of reads per sync. Add one only once a refusal is seen.
- **Another app reaches OpenWatch through OpenLink only.** `link/OpenWatchLinkService` is
  the one exported entry for apps; every call is gated by `OpenLinkHostCore`'s trust store,
  answered from memory on the binder thread, and never carries a Health Connect record, a
  notification or the scale's key. A live reading that comes out of Health Connect (earbuds
  through LibrePods) goes only to an app that may read it there itself (`link/LinkHealthReads`). The library is the `openlink/` submodule; its spec is
  `openlink/docs/spec.md`.
- **A missing permission is `ScreenError.PermissionDenied`.** Use `isPermissionFailure()` /
  `toScreenError()`; never pattern-match exception messages.
- **Nothing waits on the main thread.** No `runBlocking` in `src/main`
  (`NoRunBlockingRatchetTest`); Health Connect and Room calls are `suspend` on
  `dispatchers.io`; a receiver never holds a broadcast for a Health Connect read.
- **Text that leaves the app is structure, not data.** A log line logs a count or passes the
  throwable, never a value (`LogMessageInterpolationRatchetTest` holds the count).
- **Every locale ships complete for the copied strings.** A key that comes from OpenVitals is
  re-extracted with `scripts/extract-strings.py`; a key OpenWatch adds lives in `values/`
  until it is translated. `python3 scripts/verify-translations.py` checks the files.
- **Room is at version 7.** The database is `:core:data`'s, its exported schemas in
  `core/data/schemas`. A change means a `MIGRATION_7_8` in `data/local/OpenWatchMigrations`, a bump
  and its case in `OpenWatchDatabaseMigrationTest`, never `fallbackToDestructiveMigration`. The three
  device tables are named as OpenVitals' are, and also key their rows by the device's id salt.
- **A device family is a module that binds itself** (decision 4, 2026-11). A family in a Gradle
  module of its own, `:devices:<vendor>`, declares its own Hilt module, which binds its family
  into the `DeviceFamily` map (`@StringKey` with its persisted name), its ports, stores and
  startup actors. Only `:app`, those modules and the screen modules (`:feature:*`) declare Hilt
  modules (not `:devices:core`, a contract or a protocol module, a `:core:*` module, the link
  host, nor the app's `devices/` packages), and a device module depends on no other family, on
  no screen module and not on the app. A screen module depends on no device family but the one
  its name ends with (`:feature:<screens>-<family>`, a family's own screens).
  `DevicesLayeringTest` holds it.
- **The ratchets hold.** `DevicesLayeringTest` (who declares Hilt modules, see above),
  `CompanionPairingWiringTest` (an Activity calls `attachToActivity`),
  `GarminSessionConfinementTest`, `FileSizeRatchetTest` (800 lines, with a ceiling list),
  `FunctionLengthRatchetTest` (the count over 150 lines only falls), `NoRunBlockingRatchetTest`,
  `SuspendRunCatchingRatchetTest`, `GattConnectionRatchetTest`, `PackageDirectionTest` (which
  package may import which), `LogCallersRatchetTest` (which files may write to the log) and
  `HealthPermissionsTest`. The file-size, function-length, `runBlocking` and log ratchets cover
  the watch app and `:wear:recording-core` too, `WearPackageDirectionTest` holds the watch
  app's package direction and `WearVendorNamesRatchetTest` where it may name a watch vendor.
  When one fails, fix the code, not the test.
- **Tests test the app's code, and only that.** No test, CI job or script check reads the
  docs, `PRIVACY.md`, `AGENTS.md` or any other Markdown, compares them with the code, or fails
  on a link; never add one. When code changes what a doc says (the health data table in
  `PRIVACY.md` and `docs/app/permissions.md`, a package, a module), fix the doc by hand in the
  same commit.
- **A watch vendor is a package, and a sensor's quirk is a fact.** What only one Wear OS vendor
  has (a private service, a vendor sensor type, a vendor settings key, a vendor permission) is
  reached from `wear/.../vendor/<name>` and handed back as a contract of `wear/.../sources`; no
  recorder, screen or pure-core class names a vendor, beyond the stored and sent names that are
  never renamed (`MeasurementSource`, the link's tokens). How a standard sensor behaves on one
  watch (no buffer, no waking variant) is decided from the sensor's own facts, never from
  `Build.MANUFACTURER` or a model name. One APK serves every watch. Each vendor, what is reached
  of it and under which grant: `docs/engineering/watch-vendors.md`.
- **A health permission is in the catalog, or it is not declared.**
  `healthconnect/HealthDataCatalog` lists every health permission of both manifests by the
  device its data comes from; the app shows that list, and `HealthPermissionsTest` holds the
  manifests and the records the integrations build to it. A new type means its catalog row,
  its line in `PRIVACY.md` and `docs/app/permissions.md`, and Play's health declaration,
  before it ships.

## Rules

- Protocol changes for the Wear OS link go in `:wearlink`, never into a copy.
- A new device integration is a module `:devices:<vendor>` (its pure protocol in
  `:devices:<vendor>:protocol`): it implements the `devices/core` ports, opens a BLE link only
  through `GattLink` under a radio lease, keeps its protocol code transport-free, binds itself
  in its own Hilt module, and is one `implementation` line in the app's build file. A family
  whose devices need no flow of their own declares a `DevicePairing` and gets the app's add
  flow, Home's "Other devices" list and the generic device panel; one that pushes its data
  hands each measurement to the `MeasurementSink`, which keeps it before Health Connect has it.
  A family with screens of its own brings them beside its other screens and binds them, under
  its persisted name, into the generic screens' contributions (`features/device/DeviceContributions.kt`:
  its own destination, its panel in the device screen, its pairing in the add-a-watch flow); the
  generic screens never name a family, and the device module holds no screen.
- A health calculation goes into health-calculations, not into `:core:model`, `:wear` or a
  feature: one copy, so both apps give the same number. Moving the submodule changes
  OpenVitals' numbers too, so it moves in both apps together.
- Keep the copied code close to OpenVitals where it can be: a fix that applies to both
  repositories is easier to carry across when the files still read the same.
- Prefer one ViewModel per screen; ViewModels own loading state and call repositories.

## Verification

`./gradlew verifyCi` (phone app and its modules) and `./gradlew verifyWearCi` (watch app), or
`scripts/ci-android-gradle.sh <task>` on a machine without the SDK pieces set up. The
instrumented tests run on emulators on every push to `main` (`.github/workflows/android-test.yml`);
a test that needs real hardware carries `@RequiresDevice`. See
`docs/engineering/development.md`.

## Releases

One release ships both form factors: the version lives in `gradle.properties`
(`openwatch.versionCode`, `openwatch.versionName`), the watch adds 2000000000 to the code,
and `.github/workflows/release.yml` signs both with one key and uploads the phone bundle to
the Play `beta`/`production` tracks and the watch bundle to `wear:beta`/`wear:production`.
`scripts/release.sh X.Y.Z` cuts a release; the procedure is `.claude/skills/release/SKILL.md`.

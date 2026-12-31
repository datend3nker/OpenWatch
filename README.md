# OpenWatch

The devices half of [OpenVitals](https://github.com/Hale-MTU/OpenVitals): a Wear OS
watch app, the phone-to-watch link, and a phone app that pairs a Garmin, Huawei or Wear OS watch,
a Xiaomi S400 scale and an Omron blood pressure monitor, copies what they record into Health
Connect, and manages them. OpenVitals stays the dashboard that shows the data; OpenWatch is
where it comes from.

No account, no server: the phone app declares no `INTERNET` permission, and everything
travels over Bluetooth between the device and the phone. Open source under AGPL-3.0-or-later.

## What it does

- **Garmin watches**, over Garmin's own Bluetooth protocol: sync of activity, sleep and
  wellness files, written to Health Connect where it has a record type; notification
  forwarding, the watch's settings tree and alarms, find my watch, music controls, calendar
  and weather on the watch, CoMaps guidance on the wrist, a GPS ephemeris upload, saved
  locations, and the drinks logged on the watch's hydration widget. The watch-only measurements Health Connect cannot hold (stress, Body Battery,
  sleep score and the like) stay in OpenWatch's own database and its Watch Data screen.
  Notifications go to the watch from every app or only the ones you choose, and what Android
  hides on the lock screen stays hidden. A sync says what it could not bring, and its steps
  (no readings, dates or names) can be copied from the watch's screen into a report.
- **Huawei bands and watches**, over Huawei's own Bluetooth protocol, with no Huawei app or
  sign-in: steps, distance, calories and heart rate by the minute, resting heart rate, blood
  oxygen, sleep with its stages, heart rate variability, and workouts recorded on the band with
  their route, and from a watch with a cuff (tried on a WATCH D2; a D3 is expected to work) its blood
  pressure readings, written to Health Connect; stress, a night's sleep score, mood, sleep apnea risk
  and, from a band with a barometer, the altitude through the day on the band's data screen. While the band is near, the phone keeps a link to it for
  notifications (with replies and a call's buttons), weather, music controls, find my phone and
  find my band. The band's alarms, watch faces, settings (continuous heart rate, detailed sleep,
  blood oxygen, alerts, the move reminder), the phone's calendar, the phone's GPS for an outdoor
  workout and a remote shutter for the phone's camera are set from the phone. A band set up
  with the Huawei Health app pairs with its Huawei ID and needs no reset, one paired with another
  app is paired again in place. A watch with a GPS can get satellite data from
  [OpenBridge](https://github.com/Hale-MTU/OpenBridge) 0.3.0 or later (experimental, off by default), and a route to
  follow, music and a picture for its photo face can be sent from the phone. With its switch on, a run, walk or ride
  OpenVitals records shows on the band as it goes, with the band's heart rate and cadence sent back to the recording
  (not yet tried on a band). Tried on a HUAWEI Band 11; the other models of the same protocol are expected to work.
- **Wear OS watches**, through the OpenWatch watch app in `wear/`: heart rate, steps and
  floors recorded on the watch, synced to Health Connect on a tap or a schedule, with an
  estimated sleep session per night, naps as their own sessions and the night's resting heart
  rate. At night the watch also measures heart rate variability and, when you switch it on,
  the breathing rate; on a Samsung watch, SpO2 and skin temperature too, and skin temperature
  on a Pixel Watch, where it can also be measured all day. Workouts recorded on
  the watch, with GPS, heart rate, distance and climb, reach Health Connect with their route
  and an estimate of their active calories. The watch app opens on today's dashboard, where
  each figure opens its own day, week and last night; a quick log for water, weight, blood
  pressure and other values entered on the wrist; spot measurements of heart rate, HRV, air
  pressure and, on a Samsung watch, blood oxygen, a body composition and an ECG, kept with its trace for the phone; and workouts with heart rate zones,
  a goal set before the start (a time, a distance, a pace, energy, intervals or a heart rate
  zone), auto-pause, a recovery measurement and a summary that matches what the phone writes. A
  run's dynamics (cadence, estimated ground contact, impact, arm swing), a pool swim's lengths
  and strokes, the strokes on a rowing machine, an elliptical or a stepper, and a strength
  workout's sets and repetitions are worked out on the watch from its motion sensors, the lower button runs a workout without touch (a press turns the page, a hold pauses, and a long hold while paused ends it), a detected
  walk, run or ride can start and end by itself, and a full-screen reminder to move comes after fifty minutes of sitting. It
  offers six tiles and four watch face complications, shows the sleep, energy and distance
  the phone knows, and its settings and daily goals can be changed from the phone. With a
  watch's switch on, it shows the phone's notifications, and a dismissal, a button, a reply or
  a call's answer on the wrist reaches the phone.
- **Xiaomi Body Composition Scale S400 and S400 Pro**: every weigh-in saved to Health Connect
  as it happens, with the app open or closed, decoded from the scale's own broadcast with the
  key from your Xiaomi account. Weight and heart rate as measured; body fat, lean mass and
  body water estimated on the phone.
- **Omron X2+ Connect and M2+ Connect blood pressure monitors**: each reading taken since the
  monitor was added saved to Health Connect with its pulse soon after you take it, read over
  Omron's own protocol; what the monitor flags on a reading (an irregular pulse, movement, a loose
  cuff) shown with its last readings.
- **Standard Bluetooth devices**: a heart rate strap (live heart rate, one record a minute
  while it is collected), a bike's speed, cadence and power sensors and a running foot pod
  (streamed to an app that records the workout, such as OpenVitals), and a weight scale, a blood pressure monitor and a glucose meter on
  the Bluetooth standard profiles, whose readings reach Health Connect when the device wakes.
- **AirPods and Beats through [LibrePods](https://github.com/kavishdevar/librepods)**: the heart
  rate LibrePods writes to Health Connect from earbuds that measure it (AirPods Pro 3), read back
  as their live heart rate while another app records an activity. OpenWatch opens no link to the
  earbuds and writes nothing.
- **OpenVitals and other apps on the phone**, over
  [OpenLink](https://github.com/Hale-MTU/OpenLink): the body profile kept the same in both
  apps, the paired watches and the scale with battery and last sync, when and which kinds of data
  OpenWatch wrote to Health Connect (never a value), a sync on request, and a
  watch's live heart rate while the other app records an activity, or a workout the watch
  records for it; a run's dynamics and the ECGs from a Wear OS watch; and, from OpenVitals, the elevation
  tiles that correct a Garmin or Huawei workout's altitudes. OpenVitals connects
  without a prompt; any other app waits for your answer on the Connected apps screen, where
  each thing an app may do has its own switch.

Which models have been tried, and how much battery the watch app costs on a Wear OS watch:
[docs/features/devices.md](docs/features/devices.md).

Several watches can be paired, a second one of the same kind keeping records of its own, and
the app lists every Health Connect data type it reads and writes, the device it comes from and
why.

The device code, its screens and its tests came from OpenVitals 2.16.0 unchanged where the
seams allowed; [docs/features/watches.md](docs/features/watches.md) describes the behaviour.

## Layout

| Module | What |
| --- | --- |
| `app/` | The phone app: `devices/` (the Garmin stack, the Wear OS phone side, the scale listener), `features/` (the screens), `healthconnect/` (the one gateway to Health Connect), `activityimport/` (FIT activity files), `data/` (Room and the preference stores) |
| `core/` | What the app is built on: `core/model` (the device models, the unit preferences), `core/fit` (FIT decoding), `core/devices-api` (the device contracts: families, the sync port, pairing), `core/health-api` (the record sink and the reads the devices use) |
| `devices/` | The device protocols, pure Kotlin: `devices/garmin/protocol` (GFDI, the session, file sync, the FIT wellness decoder), `devices/xiaomi/protocol` (the S400 scale's codec) |
| `health-calculations/` | The calculations shared with OpenVitals, from [Hale-MTU/health-calculations](https://github.com/Hale-MTU/health-calculations), a submodule taken as a composite build: the sleep estimate, energy, heart rate, the night HRV and breathing rate, the body profile |
| `wear/` | The Wear OS watch app |
| `wearlink/` | The line protocol between the two, pure Kotlin, compiled into both apps |

[AGENTS.md](AGENTS.md) holds the rules the code follows and
[docs/engineering/architecture.md](docs/engineering/architecture.md) the map.

## Build

JDK 17 or 21 and the Android SDK (platform 37, build-tools 37.0.0).

```bash
./gradlew :app:assembleDebug
./gradlew :wear:assembleDebug
```

The gates: `./gradlew verifyCi` for the phone app and `./gradlew verifyWearCi` for the watch
app; see [docs/engineering/development.md](docs/engineering/development.md). A watch app you
built yourself is installed over Wi-Fi adb:
[docs/how-to/wear-os-sideload.md](docs/how-to/wear-os-sideload.md).

## Releases

Both apps share the `applicationId` `tech.mmarca.openwatch`, so one Google Play listing
carries both form factors, and one release ships both. A nightly build is published every
night to the `nightly` GitHub prerelease and to Play open testing; a tagged version gets its
own GitHub release and goes to open testing, then to production once approved. The GitHub
release holds the signed phone APK, a signed debug APK, the signed watch APK and both app
bundles, for a sideload or a Play upload by hand. The pipeline, its secrets and the release
procedure are in [docs/engineering/development.md](docs/engineering/development.md); the
Play listing text is under `fastlane/metadata/android/`. The privacy policy is
[PRIVACY.md](PRIVACY.md).

## Coming from OpenVitals

OpenVitals 2.16.0 and earlier synced watches and the scale themselves; from 2.17.0 that is
OpenWatch's job, and an updated OpenVitals says so once, with a link here. Three things
to know:

- **Health Connect records belong to the app that wrote them.** OpenWatch cannot update or
  delete a record OpenVitals wrote. The sync cursors and file watermarks start empty, so
  OpenWatch's first sync imports what the watch still holds, as new records under OpenWatch.
- **The Wear OS watch app is a different app.** It installs beside OpenVitals' old watch app
  under its own id and answers only OpenWatch's phone app (a different link UUID). Uninstall
  the OpenVitals watch app so the two do not both record the sensors.
- **The watch-only Garmin data is not copied over.** Stress, Body Battery and the other
  measurements OpenVitals kept on the phone are not in Health Connect; OpenWatch fills its own
  store from the next syncs.

OpenVitals and OpenWatch talk over [OpenLink](https://github.com/Hale-MTU/OpenLink) on the
phone: the body profile, the paired watches for OpenVitals' dashboard tile, a watch's live
heart rate while OpenVitals records an activity, a run's dynamics from a Wear OS watch for
OpenVitals' run detail, and the elevation tiles imported into OpenVitals, which OpenWatch
corrects a Garmin or Huawei workout's altitudes with. OpenWatch asks before it answers an app it
does not know, on its Connected apps screen.

## Privacy

Nothing leaves the phone. Notifications forwarded to a watch are held in memory and sent to
the watch only; a secret one is never sent. The scale's key and the watches' link tokens are
kept encrypted under a key the Android Keystore holds, and stay behind when Android moves the
app to a new phone. The app has no
`INTERNET` permission, which the manifest enforces by removing the permission from every
dependency too.

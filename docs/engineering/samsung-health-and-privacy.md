# Samsung services on the watch: sources, privacy, and the SDK

> **Status (2026-11-24):** The research of 2026-11-07, and what the watch app has built on it
> since: the clean-room client in `wear/.../vendor/samsung/` (see "In the watch app" below). Its heart
> rate, intervals, SpO2 and skin temperature have run on the watch; its ECG, body composition
> and raw PPG were written from the platform's code and have **not run on a watch yet**. Every
> claim says how it was established: **device** (measured or queried on a Galaxy Watch7, SM-L310, worn overnight at
> rest), **code** (read in the decompiled APKs from that watch), **docs** (Samsung's pages), or
> **not checked**. The harness and raw results live outside this repository (`ov-bench`).

## Why this exists

OpenWatch is meant to replace Samsung Health on the watch. The watch carries Samsung's own
health stack and Google's Health Services. Before the app reaches for either, we need to know
what each can give, what it costs to ask, and whether asking sends anything to a server.

## The three ways to read the watch

| Path | What it gives | Access | License |
| --- | --- | --- | --- |
| Raw sensors (`SensorManager`) | Heart rate, steps, pressure, Samsung's raw PPG (`com.samsung.sensor.hr_raw`). HRV only by our own PPG work. | `BODY_SENSORS` / `READ_HEART_RATE` | AOSP |
| Health Services 1.1.0 | See below | Normal runtime permission | Client library Apache 2.0; the on-device service is Google's binary |
| Samsung Health Sensor SDK 1.4.1 | Heart rate with inter-beat intervals, SpO2, skin temperature, ECG, BIA, EDA, PPG, accelerometer, sweat loss | Developer Mode, or a signature registered with Samsung | Proprietary `.aar` |

**Health Services on the SM-L310 (device, `getCapabilities`):**

- Measure client: heart rate only.
- Passive monitoring: steps, distance, calories, floors, elevation gain (each as interval and
  daily total), and heart rate.
- Exercise client: about 85 exercise types. For running, biking and walking: heart rate, calories,
  distance, location, speed, pace, absolute elevation, elevation gain, steps per minute, and
  auto-pause.
- Not offered: SpO2, skin temperature, inter-beat intervals / HRV, ECG, VO2 max.

The SDK's tracker list (code): `HEART_RATE_CONTINUOUS`, `SPO2(_ON_DEMAND)`,
`SKIN_TEMPERATURE(_ON_DEMAND/_CONTINUOUS)`, `ECG_ON_DEMAND`, `BIA(_ON_DEMAND)`, `MF_BIA_ON_DEMAND`,
`PPG_*`, `ACCELEROMETER_CONTINUOUS`, `EDA_CONTINUOUS`, `SWEAT_LOSS`.

## Measured on the watch (device, night of 2026-11-07)

A foreground service held a partial wake lock and read each path alone for 30 minutes with the
screen off, then all three at once for 30 minutes. Battery charge came from
`BATTERY_PROPERTY_CHARGE_COUNTER`.

**Power: no path can be told apart.** The counter moves in steps of 284 µAh, so a 30-minute
reading is good to about ±0.3 mAh, and the idle baseline itself varied more than the paths did:

| Run (30 min) | Charge used | Mean current |
| --- | --- | --- |
| Idle, first (adb over Wi-Fi in use) | 10.5 mAh | 21 mA |
| Raw sensor | 5.7 mAh | 11 mA |
| Health Services, measure client | 4.5 mAh | 9 mA |
| Health Services, passive | 6.0 mAh | 12 mA |
| SDK, continuous heart rate | 6.5 mAh | 13 mA |
| All three at once | 6.5 mAh | 13 mA |
| Idle, last | 6.8 mAh | 14 mA |

Reading of it, not measured directly: the wake lock dominates, and the heart rate sensor runs
anyway while Samsung Health keeps continuous heart rate on, so reading it costs next to nothing
extra. What the test could not show is the cost of wake-ups: with the screen off, Health
Services and the SDK delivered their samples in batches about every 10 minutes, the raw sensor
every second. Without a held wake lock that difference matters; it needs its own test, and so
does the baseline with Samsung Health disabled.

**Health Services is Samsung's tracker underneath.** In the run with all three at once, Health
Services and the SDK delivered the same 1802 heart rate values in the same order. The raw
sensor is a different stream: mean 55.1 against 55.6 bpm, and at the best alignment the two
differ by 2.5 bpm on average and agree exactly on 25 % of the samples. Without a reference
(a chest strap) this does not say which is closer.

**Inter-beat intervals come only from the SDK.** In the 30 minutes: 1621 intervals with good
status, 41 flagged or out of range, mean 1091 ms, RMSSD over the run 59 ms. Not validated
against ECG.

**SpO2 and skin temperature.** The on-demand SpO2 run gave a finished reading (status 2,
100 %, 51 bpm) once and only low-signal status (-5) in a second run minutes later, both at rest
in bed. `SKIN_TEMPERATURE_CONTINUOUS` delivered nothing in 3 minutes through either client;
the cause is not known.

## The SDK: access rules and decision

- **Developer Mode** works for testing; Samsung says it is not meant for users. Outside it the
  platform checks the calling app's package name and signature against a list Samsung maintains
  (docs, and code below). Whether Samsung's partner programme is open was **not checked**;
  forum posts say it is paused, undated. It is turned on at the watch: Settings, Apps, Health
  Platform, then about 10 taps on the "Health Platform" title, until "[Dev mode]" shows.
- **The refusal is error 1 (device, Galaxy Watch8, platform 1.7.00.05, 2026-11-28).** With the
  mode off, an SpO2 request logged `SHS#TrackerRequestHandler: isDeveloperMode false`, then
  `onSuccess isPermitted: false`, and the listener got error callback 1 about 30 ms after the
  start; `SdkPolicyPendingQueue` then queued the package for Samsung's policy check. The
  permission check (`PermissionUtil`) had passed. With the mode on, the same request finished
  (98 %, `COMPLETE_NOTILT`) in 10 seconds. `SamsungHealthPlatform.failureOf` maps 1 to
  `SourceFailure.NOT_PERMITTED`; a spot SpO2 then fails with `SpotFailure.NOT_PERMITTED`, whose
  message names the mode, and `SamsungPlatformAccess` keeps the refusal for the Recording settings
  until any tracker delivers. Other error codes stay a plain failure.
- The `.aar` is proprietary. It does not go into this repository or into any APK we build.
- A client written from the observed Binder protocol is allowed by the project, and the
  `OpenVitals-Wearos` branch `research/wear-samsung-health-noblob` started it. It would not remove
  the access rule: the check lives in Samsung's service.

**Own client (device).** A client written from the observed Binder protocol, with no vendor
code, binds the platform service, lists the supported trackers, and receives continuous heart
rate with inter-beat intervals and on-demand SpO2 in the same shape as the SDK. In outline:
bind to `com.samsung.android.service.health` with action
`com.samsung.android.service.health.wear.sts.ACTION_SERVICE`; calls carry the token
`…tracking.IClientEventListener` and two strings, the caller's package name and the tracker
type (`HEART_RATE`, `SPO2`, `SKIN_TEMPERATURE_CONTINUOUS`, …); code 1 creates a tracker (plus an
optional user profile and exercise type), 2 registers a listener binder, 3 removes it, 4
flushes, 5 lists the types (a string list in the reply; no arguments, it names no client), 8
sets the colours of the continuous PPG tracker (a string list of `GREEN`, `RED`, `IR`, sent
before the listener is registered; code). 6 and 7 hand an exercise's state and data to the
sweat loss tracker and are not spoken. The profile in code 1 is a presence flag and then
height and weight as floats, sex (1 male, 0 female) and age as ints (code). The listener (`…tracking.IServiceEventListener`) gets code 1 with a
typed list of points, 2 with an error code, 3 when a flush is done. A point is a timestamp and
a list of `(int, float, long)` values; heart rate is at 0, its status at 2, the interval count
at 3 and `(interval, status)` pairs from 4; SpO2 has status, value, heart rate and an accuracy
flag at 0–3; skin temperature has object and ambient temperature as floats at 0–1 and the
status at 2. From the code, not yet seen on the wire: an ECG point is one of 500 samples a
second, the voltage as the float of value 0, and the first point of each group carries the
electrodes' state at 2 (0 while both are touched; the others have -1) and the group's number
at 3; a body composition point (`BIA`) has its status at 0 (0, or what stopped the
measurement: 4 and 10 the wrist, 9 the fingers, 11 dry fingers, 14 and 15 a hand or the
frame touching), then as floats body fat as a ratio and a mass, body water, skeletal muscle
as a ratio and a mass, the basal metabolic rate, the fat-free ratio and mass, and at 9 a
progress that reaches 1 with the result; a continuous PPG point (`PPG_CONTINUOUS`) has a
value and a status per colour, green at 0–1, red at 2–3, infrared at 4–5. The type names on
the wire are the plain ones (`ECG`, `BIA`), not the SDK's `_ON_DEMAND` names. The platform
computes the body composition itself, in its own library, from the impedance and the profile.
The platform keys clients by package name: the SDK and the own client in the same
app silenced each other, so the two cannot be compared side by side in one process. The
access rules above apply to the own client unchanged.

**Decision (2026-11-08):** the raw sensors are the default. The SDK itself is never used; the
own client is an optional source, off by default and offered only on a watch that has the
platform. The app cannot read Developer Mode (the platform keeps it in its private preferences,
`home_feature_sharedpreferences`, key `common_developer_mode`), so the setting on the watch
says that the source needs it and what happens without it.

**In the watch app.** One connection serves everything: `SamsungHeartRateFeed` holds the
platform's heart rate tracker while at least one reader subscribes, because a second tracker
from the same package would replace the first one's listener. Two readers can use it, each
chosen on the status screen of a watch that has the platform (`WearSettings`):
`HeartRateRecorder`, for the heart rate itself (the platform then sets the pace and the
batching; with the screen off a delivery can be minutes late, so the sleep minutes count such
a heart rate as not dense and the step counter wakes the watch itself), and the night-time HRV
windows. The platform checks a permission per tracker (`PermissionUtil`): from Android 16 the Health Connect one, `READ_HEART_RATE` for the heart rate, `READ_OXYGEN_SATURATION` for SpO2, `READ_SKIN_TEMPERATURE` for skin temperature, and `READ_ADDITIONAL_HEALTH_DATA` (Samsung's) for raw PPG, ECG and BIA; before Android 16 `BODY_SENSORS` for all. Without it the tracker is refused with an error callback; that is why skin temperature delivered nothing in the bench test. The watch asks for the permission when its switch is turned on. The same binding carries the platform's other trackers, one per type (the platform keeps one client per package with one tracker per type): skin temperature at night and SpO2 spot measurements, each switched on by itself on a watch with the platform. The night-time HRV windows take their beats from an `HrvWindowSource`:
`PpgWindowSource` (Samsung's raw PPG, beats found by `PpgBeats`) by default, or
`SamsungIbiSource` (the platform's own intervals, through `SamsungHealthPlatform`, the
clean-room client in `wear/.../vendor/samsung/`) or `SamsungPpgSource` (the platform's green PPG,
tracker type `PPG_CONTINUOUS`, set up with transaction 8, `setPpgType(appId, type, colours)`, before
its listener; each point carries the green value and its status at ints 0 and 1, and only status 0
is kept; it waits for a batch stamped after the window, like the interval source, and a window
without a measured point counts as failed) once chosen on the status screen. The choice
(`WearSettings.hrvSource`) is shown only where `com.samsung.android.service.health` answers the bind
intent from the system image, so a watch from another maker never sees it, and a store app that takes
the package name there is never bound. A callback that claims more than 100 000 points or 8 192 values
a point, or more than the bytes it carries can hold, fails the read before anything is allocated
(a first point of 535 intervals is 1 074 values; the earlier cap of 64 refused it). The recorders
see the platform only through `HeartRateSource`, `HrvWindowSource` and `SpotSource`, beside the raw
sensors' implementations, and `SamsungRecordedParcelTest` reads recorded callbacks in both parcel
layouts (with and without the length Android 13 puts before each value). The tracker runs only for the five-minute
window. The intervals carry no times of their own: the first point after a start held 535 of
them (about ten minutes of history), and with the screen off the points arrive in batches, so
`SamsungIbiWindow` times each interval back from its point and keeps the ones that ended inside
the window; a flagged interval or a gap between points breaks the run, and no difference is
taken across it. At the window's end a flush asks for the points still held, with a 15-second
limit. Not yet measured on the watch: whether the flush answers with the screen off, how long
the tracker takes to deliver its first point outside a reboot, and how the two sources' RMSSD
compare over a night.

**What the watch offers.** The platform is asked for its tracker types (code 5, over a short
binding of its own, off the main thread, ended by an answer, a failed binding or a timeout of
ten seconds) only when the wearer opens the measure list, never at the service's start: a wearer
who uses no Samsung source and never looks at the list never has the platform bound, so rule 3
holds. The answer is kept (`vendor/samsung/SamsungTrackerTypes`, preferences file `samsung_platform`), so
what the watch offers is read without waiting on the platform. Its ECG and body composition are spot
measurements (`SpotKind.ECG`, `SpotKind.BODY_COMPOSITION`): `WatchSensors` takes them from the
kept list, so the measure list shows them only where the platform listed the tracker, and not
before its first answer. An ECG that ends with a reading is kept on the watch for a month, its
recording (`SINCE ec`) and its trace in microvolts (`SINCE et`, a line a quarter second,
`WearLinkEcg`), for a phone that reads them; Health Connect has no record for an ECG.

**Continuous accelerometer (device, Galaxy Watch7, 2026-12-03).** The SDK's
`ACCELEROMETER_CONTINUOUS` is `ACCELEROMETER` on the wire, as `HEART_RATE_CONTINUOUS` is
`HEART_RATE`; the SDK's name is refused (`Permission Denied of []`) and once took the platform down.
It checks `ACTIVITY_RECOGNITION`. The platform reads the sensor in the hub at 25 Hz and hands over
300 points every 12.0 seconds, screen on or off (50 deliveries in 10 minutes, all 12 s apart); a
point carries three ints (x, y, z, 4096 to the g per Samsung's blog, not checked against the Android
sensor yet) and three floats. The tracker takes no rate: its only options are the exercise type and
the PPG set. `SamsungMotionSource` hands it back as `MotionSource` (`VendorSources.motion`):
`SleepMinuteRecorder` reads the sleep minutes from it, all day, where the plan says so
(`RecorderPlan.Plan.platformMotion`: the wearer chose a Samsung source for the heart rate or the
HRV, and left the Recording settings' "Movement" switch on, its default), and falls back to the
Android accelerometer when it refuses or fails. Each delivery is the wake-up: the heart rate's batch
is asked for in it, and the minutes close in it, so a hold needs no lasting wake lock. What it costs
a night against the lock (13.2 mAh/h) and the synced hold (~6 mAh/h) is not measured yet.

**Green PPG, ECG and body composition (code; not yet run on a watch).** All three check
Samsung's `READ_ADDITIONAL_HEALTH_DATA` from Android 16 (`BODY_SENSORS` before); the watch
asks for it when one of them is first chosen.
- *Green PPG* is a third choice for the night HRV windows (`MeasurementSource.SAMSUNG_PPG`,
  token `samsung_ppg`, `vendor/samsung/SamsungPpgSource`): the platform's green channel, analysed like
  the raw sensor's. It gains nothing over the raw sensor on a watch that has `hr_raw`; it is
  there for a watch that does not, and because the same tracker carries red and infrared, which
  no ordinary sensor does. Only the watch can choose it, since the grant is asked there.
- *ECG* (`SpotMeasurements`, over `SamsungSpotSource.ecg`): thirty seconds of unbroken contact
  (`EcgRecording`), the trace on the screen as it grows, and a heart rate from its R waves
  (`EcgHeartRate`). The rhythm is described, not judged: even or
  not (the median jump between neighbouring beat distances, under 6 % even, from 12 %
  irregular, unclear between), and, up to 100 beats a minute, whether a P wave stands before
  the beats (the stretch before each R wave averaged over the beats, found alike in the even
  and the odd ones). Tested on synthetic traces only, not against annotated recordings.
  Nothing is stored: Health Connect has no ECG record, and the link has no command for a trace.
- *Body composition* (`SpotMeasurements`, over `SamsungSpotSource.bodyComposition`): the
  platform computes it from the impedance and the wearer's height, weight, age and sex, which
  the phone sends (the body profile the workouts' energy uses too); without all four the watch
  asks for them on the phone (`SpotFailure.NO_PROFILE`). They are handed to the platform for
  the measurement and to nothing else. A run whose tracker never gets its calibration is started
  again, twice at most (`BodyCompositionRun`). The result is shown and kept as three entries
  measured on the watch (`lg`: `bodyfat`, `lean`, `bodywater`), which the phone's entries pass
  writes as body fat, lean body mass and body water, the three the scale writes.
  Skeletal muscle and the basal rate stay on the watch's screen: Health Connect has no record
  for the first, and the second is Samsung's estimate where the phone has its own.

**Sweat loss (code; first run on a watch gave no value, see the statuses below).** A run's or a walk's sweat loss, from the
platform's `SWEAT_LOSS` tracker, as Health Platform 1.7.00.05's code lays it out. Opt-in (the
watch's `sweat_loss` setting, off by default), offered only where the kept tracker list holds
`SWEAT_LOSS`, and started only for a run or a walk the wearer started (a detected one began
before it could start), with the wearer's height, weight, sex and birth year from the phone;
without all four nothing is started (a debug event counts what is missing, never the values).
`vendor/samsung/SamsungSweatLossSource` behind the neutral `sources/SweatLossSource`, driven by
`workout/WorkoutSweatLoss`:
- *Create* (code 1) takes the profile, which this tracker requires, and the exercise as the last
  string, `RUNNING` or `WALKING`; the listener (code 2) follows, on which the platform starts its
  sensors.
- *Exercise state* (code 6): `appId`, type, then `START` or `STOP`; there is no pause or resume.
  A start asked for before the binding connects is sent once the listener is set.
- *Exercise data* (code 7): `appId`, type, `SPM`, a float array with the steps per minute and a
  long array with its time; accepted only between start and stop. The cadence is the only input
  the client gives. It is sent about once a minute while the workout is not paused, from the workout's
  own step count over that minute (`SweatCadence`); a pause ends the window, and a window with no
  step yet stays open (up to three minutes), so the cadence then covers the longer interval.
- *Result*: an ordinary data callback; a point's float 0 is the sweat loss, its int 1 the status:
  0 fine, -2 a library error, -4 ended because another client started an exercise, anything
  else an error. Points before the stop are interim (errors with value 0 while the heart rate is
  unreliable or the accuracy low) and are ignored, but for -4. After the stop the first point at
  status 0 with a value above zero is the result, rounded to whole millilitres; -2 or -4 gives
  up. The result follows the stop once the platform's flushes end, a delay not measured: the
  listener stays set for at most 60 s after the stop (`SweatLossSource.RESULT_WAIT_MILLIS`),
  then the tracker is dropped with no value. Meanwhile the watch does not hand the workout to
  the phone (`WorkoutStore.workoutsSince`'s `heldFromMillis`, at most 70 s): the phone asks only
  for workouts after its cursor, so one taken without its result would never get it.
- *Statuses above zero* (Samsung's API reference, `ValueKey.SweatLossSet`): 1 to 127 are bits 0 to 6,
  several may be set: 0 the exercise under 5 minutes, 1 under 2 km or 90 kcal or less burned, 2 a
  sweat loss under 100 ml, 3 over 20 % of the heart rate values zero, 4 over 20 % of the steps per
  minute zero, 5 initialisation failed, 6 a mean cadence at or below 110. A first run on a watch
  ended with 6 (bits 1 and 2) and 14 (bits 1, 2 and 3) and no value: the cadence handed over was
  zero for many minutes, as the step counter delivers in bursts (`SweatCadence` now holds a window
  with no step open until the next burst, for up to three minutes).
- The unit is very likely millilitres, but the code does not prove it; the watch says "ml".
  The value is written into the workout's stored header (the `WO` line's eighth field) and the
  phone adds "Sweat loss N ml" to the session's notes in Health Connect; there is no Health
  Connect record for it. A discarded workout cancels the tracker, and a workout recovered after
  the app was killed has no value.

**Blood pressure: not there.** The platform's tracker list has no blood pressure type (code:
`HealthTrackerType`, `TrackerManager`), and nothing in the decompiled platform mentions one.
Samsung's cuff-calibrated blood pressure is the Samsung Health Monitor app's own, a separate
package with its own algorithm and regional approval; it was not on the test watch and is not
analysed. An estimate of our own from the 25 Hz PPG is not built: without a validated model
it would be a number that looks like a measurement.

## What leaves the watch

Method: APKs pulled from the watch (Health Platform 1.7.00.05, Samsung Health 7.1.2.003, Health
Monitor 1.4.5, Health Services 0.99.6), decompiled with `jadx`, read. No code is copied into this
repository. Strings and class names show what the code can do, not what runs.

**Traffic and rights (device).** Per-package bytes from `dumpsys netstats detail` over about
2.7 days, and the network permissions each package declares:

| Package | Received | Sent | Declares |
| --- | --- | --- | --- |
| `wear.shealth` (Samsung Health) | 4.8 MB | 162 KB | `INTERNET` |
| `service.health` (Health Platform; the SDK binds here) | 18 KB | 4.9 KB | `INTERNET` |
| `shealthmonitor` | none | none | `ACCESS_NETWORK_STATE` only |
| Google Health Services | none | none | not seen in the check |

**Health Platform (code).**

- **No sensor-value upload was found.** The only network code is the SDK policy client, built
  on OkHttp and Retrofit.
- **Policy client.** `GET sdp/policies?serviceId=<calling app's package name>` and
  `GET sdp/blocklist`, against `api.samsungknowledge.com/knowledge-ws/v1.3/`. The only header
  set is `User-Agent: okhttp/4.11.0`; no device or account id was found. The server still sees
  the IP and the package name. `sdp/blocklist` runs daily; `sdp/policies` runs when a caller is
  not in the local cache. **In Developer Mode the platform skips this check entirely**
  ("No need to check service policy"), so the SDK in Developer Mode makes no policy request.
- **Analytics.** When an app calls `setEventListener`, the platform builds event `HPR2001`
  holding the **package name** and the **tracker type**, for Samsung Analytics. The analytics
  library refuses to send unless the system setting `setting_diagnostic_data_agree` is `1`
  ("user do not agree"). On the test watch it is `0`.
- **Not checked:** the policy sync's request body beyond the interface; what the daily job sends
  besides the URL; a packet capture.

**Overnight (device, 10 hours with the harness, own client and SDK in use).** The harness, the
own client, Health Services and Samsung Health sent nothing. The platform sent 2.6 KB and
received 9 KB.

**That traffic is the daily blocklist fetch (device and code).** The platform's only traffic in
two days fell in the 11:00–12:00 bucket each day (2.2 KB sent on 11-06 over the phone's
Bluetooth proxy, 2.6 KB on 11-07 over Wi-Fi). `SdkPolicyJobService` is a periodic network job
(one day) and ran at 11:36 for half a second. It fetches `sdp/blocklist`, which carries no
package name and, unlike the per-app check, runs in Developer Mode too. The signature check
itself is local: the platform compares the caller's signing certificate with the stored
`credentials` and sends neither.

**Samsung Health (`wear.shealth`).** The strings include `shealth-api.samsunghealth.com`,
`api.samsungcloud.com`, `firebaseinstallations.googleapis.com`, `api.weather.com` and
`api.calm.com`. This is the package that sends data. **Its code is not analysed yet.**

## Keeping the services private

On the watch, once, reversible, over `adb`:

```
# the consent must stay 0 (read it; do not rely on it alone)
adb shell settings get system setting_diagnostic_data_agree

# deny the network to a package, then read the bit back
adb shell cmd connectivity set-package-networking-enabled false com.samsung.android.service.health
adb shell cmd connectivity get-package-networking-enabled com.samsung.android.service.health

# undo
adb shell cmd connectivity set-package-networking-enabled true com.samsung.android.service.health
```

The command exists on the SM-L310 (device, `cmd connectivity help`). It sets a deny bit in the
`FIREWALL_CHAIN_OEM_DENY_3` chain. **Not yet tried:** that the SDK and the sensors keep working
with the platform denied, whether the rule survives a reboot, and what denying `wear.shealth`
does. Verify any change with a netstats delta, not with the command's own answer. The rule is
lost on reboot (tested); set it again after every start.

Denying `service.health` is safe for the Developer Mode path, which needs no policy fetch. It
would break a non-Developer-Mode SDK call, which fails anyway.

**Network deny tested (device, 2026-11-07).** With the network denied to
`com.samsung.android.service.health` and `com.samsung.android.wear.shealth`, the own client and
the SDK still bound, listed the trackers and received heart rate points (the watch was on the
charger, so the points carried the off-wrist status). The rule read back as `deny`. Not yet
**Incident, cause not isolated (device, 2026-11-07, 22:29–23:11).** After a reboot, with the
rule set again about two minutes later for both Samsung packages, Samsung's own heart rate
produced nothing for 40 minutes: the platform's tracker started and the sensor HAL enabled the
Samsung sensor (`enable 24 from SemSensorServices`), but no event came back, to the SDK, the
own client or the Samsung Health app, while the plain Android heart rate sensor kept working.
Allowing the network again did not help; a reboot with no rule set did, and both Samsung Health
and the own client got heart rate again within about two minutes. Candidates, not yet tested
one at a time: the rule set while Samsung's services were still starting, and state left by the
harness (with the batch sensor registered, the platform delivered only part of its data and the
own client none). Until that is settled, do not deny the Samsung packages early after boot.

**The rule does not survive a reboot (device):** after a restart both packages read `allow`
again, so it has to be set anew after every boot, and the platform's daily job may run before
that. Worn runs under the rule (evening of 2026-11-07, after
3.5 days of uptime) delivered heart rate through the SDK.

## Google Health Services, read (code and device)

- **No sockets of its own.** The APK declares no `INTERNET` and has no network code.
- **Telemetry through Play Services.** It bundles Primes (performance metrics: memory, crashes,
  timers, jank, battery, network, storage, CPU profiling) logging to the Clearcut source
  `WEAR_HEALTH_SERVICES_ANDROID_PRIMES`, and Phenotype, which sets those flags from Google's
  side. Both leave through `com.google.android.gms`, so the traffic cannot be told apart from
  other apps' in the netstats. It registers a listener on Google's usage-and-diagnostics
  opt-in (`IUsageReportingOptInOptionsChangedListener`) and carries Google's consent-verifier
  library; that every upload is gated by that opt-in is **not proven** from the obfuscated code.
  No health values were seen in a log path, which is not the same as their absence.
- **It measures nothing itself.** It is a front end for the shared library
  `clockwork-healthservices`, which talks to the system service `HealthService`
  (`IHealthService`), backed by the vendor HAL
  `vendor.google_clockwork.healthservices.IHealthServices/default`, implemented here by Samsung.
  That is why it delivered the SDK's values.
- **The system service offers more than the public API**: automatic exercise detection,
  sleep, fall and abnormal heart rate detection, auto pause and stop, rep counting, golf shots.
- **An ordinary app cannot reach it.** The library is free to load, but SELinux denies the
  lookup: `avc: denied { find } … scontext=untrusted_app … name=HealthService`. Only the
  public Health Services API reaches these features, as far as it exposes them.
- **Removing it.** Samsung Health uses its exercise and passive clients; the Health Platform and
  the own client do not. Once Samsung Health is gone it can be disabled for the user
  (`pm disable-user`), reversibly. What else on the watch uses it (complications, Google apps)
  is not known; disable and watch before going further.

## Which heart rate sensor for what (device list; the use cases are Android sensor semantics)

| Sensor | What it is | For |
| --- | --- | --- |
| `Samsung HR None Wakeup Sensor` (type 21, non-wake-up) | Delivered only while the CPU is awake; while it sleeps, samples sit in the hub's FIFO and old ones drop when it is full | Live values on screen, a workout that holds a wake lock, spot measurements |
| `Samsung HR Batch Sensor` (type 21, wake-up) | The hub wakes the CPU when its FIFO nears full or the report latency passes, so nothing is lost while asleep | All-day and night heart rate at few wake-ups; can replace the 10-minute alarm of the power-save mode |
| `com.samsung.sensor.hr_raw` | Raw PPG at about 25 Hz | Own beat detection and HRV, in short still windows only |

**Measured (device, 2026-11-07 evening, worn).** The batch sensor is a wake-up sensor with a
FIFO of 600 events, ten minutes at 1 Hz. Run side by side for 3 minutes, the batch and the
non-wake-up sensor gave the same values (99 % identical, no offset): one heart rate stream,
two ways of delivery. The SDK and Health Services are a separate computation by the platform,
with inter-beat intervals, and differ from the sensor stream. While the batch sensor was
registered (60 s report latency), the SDK received only 88 points in 5 minutes and the own
client none in 3 minutes; the non-wake-up sensor did not have that effect overnight. The cause
is not known. Not yet measured: the batch sensor's power use with no wake lock held.

## Where the detection logic lives (device)

- The vendor HAL `vendor.google_clockwork.healthservices.IHealthServices/default` is declared in
  `/vendor/etc/vintf/manifest/sensors.default.xml` and runs in
  `android.hardware.sensors-service.multihal` (sub-HAL `sensors.default.so`, 32-bit ARM),
  beside `vendor.samsung.semsensorservices`. Its interface is thin: an auto-start config is an
  exercise type, an event is a type code (fall, sleep, wake-up, high or low heart rate), so the
  detection logic sits in the HAL and in the sensor hub's firmware. The shell may not read
  either (`Permission denied` under `/vendor/lib/hw` and `/vendor/firmware`).
- Hub sensors an ordinary app can read: heart rate (wake-up batched and non-wake-up),
  `hr_raw`, step detector and counter (`ACTIVITY_RECOGNITION`), accelerometer, gyroscope,
  magnetometer and their fused sensors, barometer, `Samsung Altitude Sensor`, both off-body
  detectors and `wrist_tilt_gesture` (no permission).
- Behind `com.samsung.permission.SSENSOR` (`signature|privileged`, never granted to an ordinary
  app): `SContext` (the hub's context engine), `Samsung Movement Sensor`, `Samsung Skin Temp
  Sensor`, `Samsung GPS Batch`, `Samsung wrist down Sensor`. Skin temperature and the like reach
  an ordinary app only through the Health Platform, that is through the SDK or the own client.

## Play Services' diagnostics

Clearcut, which carries Health Services' Primes metrics and other apps' logs, uploads to
`https://play.googleapis.com/log/batch` (string in the Play Services APK on the watch). Ways to
stop it, none tried: switch off usage and diagnostics in the watch's Google settings; deny the
network to `com.google.android.gms` (stops all of Play Services: account, Play Store, push);
or resolve `play.googleapis.com` to nothing through a filtering Private DNS on the watch,
which may break other Google functions on that host and must be checked on both the Wi-Fi and
the phone's Bluetooth proxy path.

## What the app can check and enforce

| Question | Answer | How sure |
| --- | --- | --- |
| Is the diagnostic consent on? | Yes. `Settings.System.getInt(..., "setting_diagnostic_data_agree", 0)` is a public read. | Reading the key is standard Android; the key name is from the platform code. |
| Did a Samsung package send traffic? | Probably, with the Usage Access special permission and `NetworkStatsManager.queryDetailsForUid`. | **Not tested on the watch.** The platform grants other users' apps' stats at "user" level to holders of `PACKAGE_USAGE_STATS`; confirm before building on it. |
| Is the deny rule set? | **No.** No public API reads another package's firewall bit. | Not checked beyond the absence of an API. |
| Can the app set the rule? | **No.** It needs the shell or a system permission. | `cmd connectivity` runs as shell. |

Ways to enforce from the phone app, none chosen: a documented one-time `adb` step (the honest
default); a local VPN that drops the traffic of named packages (no root, but it takes the
single VPN slot and shows a system consent; **not tried on Wear OS**); a Shizuku-style helper
(heavy, not FOSS-minimal). The app can at least show the consent value and the traffic, and say
plainly that the deny rule is outside its reach.

The watch app does the first part: its status screen shows Samsung's diagnostic consent
(`SamsungDiagnostics`), on a watch that has the setting.

## Rules for OpenWatch

Accepted on 2026-11-08 and carried into `AGENTS.md`.

1. The SDK `.aar` stays out of the repository and out of every build.
2. The default sources are the raw Android sensors. Health Services is not a dependency: it is
   to be disabled on the watch, and it adds no metric the raw sensors lack except through the
   exercise client.
3. A Samsung Health Platform source, if one is added, is opt-in, is the clean-room Binder
   client, needs Developer Mode, and never runs without it, so the policy request, which
   carries the package name, is never made.
4. The watch app declares no network permission; its manifest removes `INTERNET`,
   `ACCESS_NETWORK_STATE` and `ACCESS_WIFI_STATE` as the phone app's does.
5. A text that leaves the app is structure, not data, as already required in `AGENTS.md`.
6. The network deny rule for Samsung's packages is a documented `adb` step, not an app
   feature: the app can neither read nor set it, it does not survive a reboot, and it is not
   set early after boot (see the incident above).

## Open items

- Analyse `wear.shealth`: cloud endpoints, what is sent, whether it respects the consent.
- Power without a held wake lock, and the idle baseline with Samsung Health disabled.
- Accuracy against a chest strap for heart rate and inter-beat intervals.
- Run the ECG, body composition and raw PPG trackers on a watch: the point layouts, the PPG
  tracker's sample rate and its flush with the screen off.
- Where an ECG trace and its description should go: no Health Connect record, no link command.
- The ECG rhythm description against annotated recordings.
- Test the deny rule: SDK and sensors with the platform denied; reboot persistence.
- Test `NetworkStatsManager` access to other packages on the watch.

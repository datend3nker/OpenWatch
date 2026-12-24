# Permissions

OpenWatch asks for permissions by purpose. The app removes inherited network permissions
during manifest merge and ships no `INTERNET`, network-state or Wi-Fi-state permission.

This page mirrors `app/src/main/AndroidManifest.xml` and, for the watch app, `wear/src/main/AndroidManifest.xml`.

## Health Connect Write Permissions

What a watch sync writes: `WRITE_STEPS`, `WRITE_DISTANCE`, `WRITE_EXERCISE`,
`WRITE_EXERCISE_ROUTE`, `WRITE_ELEVATION_GAINED`, `WRITE_ACTIVE_CALORIES_BURNED`,
`WRITE_TOTAL_CALORIES_BURNED`, `WRITE_HEART_RATE`, `WRITE_RESTING_HEART_RATE`,
`WRITE_HEART_RATE_VARIABILITY`, `WRITE_BASAL_METABOLIC_RATE`, `WRITE_FLOORS_CLIMBED`,
`WRITE_SPEED`, `WRITE_POWER`,
`WRITE_OXYGEN_SATURATION`, `WRITE_RESPIRATORY_RATE`, `WRITE_SKIN_TEMPERATURE`,
`WRITE_VO2_MAX`, `WRITE_SLEEP`. Steps cadence falls under `WRITE_STEPS` and cycling cadence under `WRITE_EXERCISE`:
Health Connect has no separate cadence permission.

Three of these are written only for a watch that measures them and only while their option is
on: `WRITE_RESPIRATORY_RATE` from a Wear OS watch (the "Breathing rate from the watch" switch in
Settings, on by default), `WRITE_OXYGEN_SATURATION` from a Samsung watch and `WRITE_SKIN_TEMPERATURE`
from a Samsung watch or a Pixel Watch (the "SpO2 hourly at night" and "Skin temperature at night" switches on the watch's
settings card, off until the user switches them on).
Skin temperature is one record per night, the difference from the wearer's own usual night,
taken over the time asleep, not the whole bedtime schedule.
A Garmin watch's oxygen saturation and respiratory rate come with its files.

A Huawei watch with a cuff (a WATCH D2 or D3) also writes `WRITE_BLOOD_PRESSURE` for each reading,
with the pulse as `WRITE_HEART_RATE`. Without the blood pressure grant the watch is not asked for
its readings, so they wait on it, and the sync names the missing grant.

What the entries made on a Wear OS watch write, each when the phone pulls it: `WRITE_HYDRATION`,
`WRITE_WEIGHT`, `WRITE_BLOOD_PRESSURE`, `WRITE_BODY_FAT`, `WRITE_OXYGEN_SATURATION`,
`WRITE_RESPIRATORY_RATE`, `WRITE_BODY_TEMPERATURE`, `WRITE_BLOOD_GLUCOSE`, `WRITE_HEIGHT`,
`WRITE_LEAN_BODY_MASS` and `WRITE_BODY_WATER_MASS` (a value logged in
the watch's quick log: a hand-logged blood oxygen or breathing rate is written whatever the night
switches say), `WRITE_MINDFULNESS` (a breathing session, only where Health Connect
stores mindfulness sessions), and `WRITE_HEART_RATE`, `WRITE_HEART_RATE_VARIABILITY` and, on a
Samsung watch, `WRITE_OXYGEN_SATURATION` (a spot measurement). An entry whose write is not granted
waits on the watch, and the watch's card asks for the grant; the entries whose write is granted go on.

A workout recorded on a Wear OS watch also writes `WRITE_VO2_MAX`: an estimate for a walk or run
with a route, from the heart rate the watch recorded and the body profile's resting heart rate,
left out without the grant while the session is written.

What a scale weigh-in writes: `WRITE_WEIGHT`, `WRITE_BODY_FAT`, `WRITE_LEAN_BODY_MASS`,
`WRITE_BODY_WATER_MASS`.

What a heart rate strap on Bluetooth's standard Heart Rate profile writes: `WRITE_HEART_RATE`, one
record per minute of what it streamed while its screen was open or an app you allowed recorded
with it. A bike's speed, cadence or power sensor and a running foot pod on the standard Cycling
Speed and Cadence, Cycling Power or Running Speed and Cadence profiles write nothing: what they
stream goes to their screen and to the app that records with them, which writes it with the
workout. What a device on the standard Blood Pressure, Glucose or Weight Scale profile hands over
when it wakes: `WRITE_BLOOD_PRESSURE` (with the pulse as `WRITE_HEART_RATE`),
`WRITE_BLOOD_GLUCOSE` and `WRITE_WEIGHT`. What a device of the standard profiles hands over waits on the phone until its grant is
in, and its device screen asks for it. What a sync of an Omron blood pressure monitor writes:
`WRITE_BLOOD_PRESSURE` for each reading taken since the monitor was added, with the pulse as
`WRITE_HEART_RATE`; a reading waits on the phone the same way.

A record whose write is not granted stays on the device; the rest of a sync goes on.

## Health Connect Read Permissions

What the estimates read: `READ_WEIGHT` and `READ_HEIGHT` (the walking energy and the body
composition), `READ_EXERCISE` (a minute inside a workout gets no walking-energy estimate),
`READ_SLEEP` (a night that already holds a sleep session is left alone, and a night's skin
temperature counts only the time inside a sleep session),
`READ_RESTING_HEART_RATE` (a day that already holds a resting heart rate is left alone, and
the heart rate zones the watch shows), `READ_HEART_RATE` (the highest heart rate, for those
zones, and a workout's energy). `READ_HEALTH_DATA_HISTORY`: the latest weight and height are
often older than the 30 days Health Connect shows without it.

What a Wear OS watch shows of the phone's: after each sync the phone hands it the last week's
nights (`READ_SLEEP`), resting heart rates (`READ_RESTING_HEART_RATE`), and each day's active
calories and distance from every app (`READ_ACTIVE_CALORIES_BURNED`, `READ_DISTANCE`). A figure
whose read is not granted stays off the watch, and a scheduled sync that cannot see other apps'
data sends none.

`READ_HEALTH_DATA_IN_BACKGROUND`: a scheduled sync with the app closed can only see other
apps' weights, workouts and sleep with this grant. Without it the sync still writes the
samples, but no estimate that depends on another app's data.

What earbuds through LibrePods read: `READ_HEART_RATE`, for LibrePods' own heart rate records
(`devices/librepods/LibrePodsHeartRate`), read back about every ten seconds while the earbuds'
screen is open or an app records with them over OpenLink, and handed to that app as their live
heart rate, never kept or written again. `READ_HEALTH_DATA_IN_BACKGROUND` lets that go on while
OpenWatch is closed, which it is while another app records. The earbuds' screen asks for both.
The heart rate goes over OpenLink only to an app that holds `READ_HEART_RATE` itself
(`link/LinkHealthReads`).

## Every Health Permission, By Source

The list the app itself shows (Settings, "What OpenWatch reads and writes"). It is
`healthconnect/HealthDataCatalog`; a manifest that declares a health permission missing from
it fails `HealthPermissionsTest`. This table is a copy of the catalog kept by hand: change it,
and the one in `PRIVACY.md`, in the commit that changes the catalog.

**Written from a Garmin watch**

| Permission | When, or what for |
| --- | --- |
| `WRITE_EXERCISE` |  |
| `WRITE_EXERCISE_ROUTE` |  |
| `WRITE_DISTANCE` |  |
| `WRITE_SPEED` |  |
| `WRITE_POWER` |  |
| `WRITE_ELEVATION_GAINED` |  |
| `WRITE_FLOORS_CLIMBED` |  |
| `WRITE_STEPS` |  |
| `WRITE_ACTIVE_CALORIES_BURNED` |  |
| `WRITE_TOTAL_CALORIES_BURNED` |  |
| `WRITE_BASAL_METABOLIC_RATE` |  |
| `WRITE_HEART_RATE` |  |
| `WRITE_RESTING_HEART_RATE` |  |
| `WRITE_HEART_RATE_VARIABILITY` |  |
| `WRITE_OXYGEN_SATURATION` |  |
| `WRITE_RESPIRATORY_RATE` |  |
| `WRITE_VO2_MAX` |  |
| `WRITE_SLEEP` |  |
| `WRITE_WEIGHT` | A weight a Garmin scale relays through the watch. |
| `WRITE_HYDRATION` | What you log in the watch's hydration widget. |

**Written from a Wear OS watch**

| Permission | When, or what for |
| --- | --- |
| `WRITE_HEART_RATE` |  |
| `WRITE_STEPS` |  |
| `WRITE_ACTIVE_CALORIES_BURNED` | An estimate of what walking cost, from your steps and your weight, and a workout's calories. |
| `WRITE_FLOORS_CLIMBED` |  |
| `WRITE_ELEVATION_GAINED` |  |
| `WRITE_SLEEP` | One estimated session per night and per nap. |
| `WRITE_RESTING_HEART_RATE` |  |
| `WRITE_HEART_RATE_VARIABILITY` | At night, on a watch that can measure it; by day too, short windows taken while your wrist is still, only when you switch on "Daytime HRV" on the watch (off by default). |
| `WRITE_EXERCISE` | A workout you record on the watch, with its route and distance. |
| `WRITE_EXERCISE_ROUTE` |  |
| `WRITE_DISTANCE` |  |
| `WRITE_RESPIRATORY_RATE` | At night only with “Breathing rate from the watch” switched on in Settings; and a breathing rate you log on the watch. |
| `WRITE_OXYGEN_SATURATION` | At night only from a Samsung watch, with “SpO2 hourly at night” switched on for that watch; and a blood oxygen you log or measure on the watch. |
| `WRITE_SKIN_TEMPERATURE` | Only from a Samsung watch or a Pixel Watch, with “Skin temperature at night” switched on for that watch. One record per night: the difference from your own usual night. |
| `WRITE_HYDRATION` | What you log on the watch, by hand. |
| `WRITE_WEIGHT` | What you log on the watch, by hand. |
| `WRITE_BLOOD_PRESSURE` | What you log on the watch, by hand. |
| `WRITE_MINDFULNESS` | A breathing session you do on the watch, where Health Connect keeps them. |
| `WRITE_BODY_FAT` | What you log on the watch, by hand. |
| `WRITE_LEAN_BODY_MASS` | What you log on the watch, by hand. |
| `WRITE_BODY_WATER_MASS` | What you log on the watch, by hand. |
| `WRITE_BODY_TEMPERATURE` | What you log on the watch, by hand. |
| `WRITE_BLOOD_GLUCOSE` | What you log on the watch, by hand. |
| `WRITE_HEIGHT` | What you log on the watch, by hand. |
| `WRITE_VO2_MAX` | An estimate from a walk or run you record on the watch with its route, when your body profile holds a resting heart rate. |

**Written from the scale**

| Permission | When, or what for |
| --- | --- |
| `WRITE_WEIGHT` |  |
| `WRITE_HEART_RATE` |  |
| `WRITE_BODY_FAT` | Estimated on the phone from the scale's measurement and your body profile. |
| `WRITE_LEAN_BODY_MASS` | Estimated on the phone from the scale's measurement and your body profile. |
| `WRITE_BODY_WATER_MASS` | Estimated on the phone from the scale's measurement and your body profile. |

**Written from a device on a standard Bluetooth profile**

| Permission | When, or what for |
| --- | --- |
| `WRITE_HEART_RATE` | From a heart rate strap, while its screen is open or an app you allowed records with it: one record per minute. |
| `WRITE_BLOOD_PRESSURE` | From a blood pressure monitor, each reading it hands over when it wakes, with the pulse it measured written as a heart rate. |
| `WRITE_BLOOD_GLUCOSE` | From a glucose meter, the readings it stored, handed over when it wakes. A check with control solution is not written. |
| `WRITE_WEIGHT` | From a scale on the standard Weight Scale profile, each weigh-in it hands over when it wakes. |

**Written from an Omron blood pressure monitor**

| Permission | When, or what for |
| --- | --- |
| `WRITE_BLOOD_PRESSURE` | Each reading taken since the monitor was added, when you sync it. |
| `WRITE_HEART_RATE` | The pulse the monitor measured with each reading. |

**Read from LibrePods, for AirPods or Beats**

| Permission | When, or what for |
| --- | --- |
| `READ_HEART_RATE` | The heart rate LibrePods writes as your earbuds measure it, read back while the earbuds' screen is open or an app you allowed records with them. Nothing is written again. |
| `READ_HEALTH_DATA_IN_BACKGROUND` | So an app you allowed gets the earbuds' heart rate while it records and OpenWatch is closed. |

**Read from Health Connect**

| Permission | When, or what for |
| --- | --- |
| `READ_WEIGHT` | For the walking calories and the scale's body composition. |
| `READ_HEIGHT` | For the scale's body composition. |
| `READ_EXERCISE` | So a minute inside a workout gets no second calorie estimate. |
| `READ_SLEEP` | So a night that already holds a sleep session is left alone. |
| `READ_RESTING_HEART_RATE` | So a day that already holds a resting heart rate is left alone, and for the heart rate zones the watch shows. |
| `READ_HEART_RATE` | Your highest heart rate, for those zones, and a workout's energy. |
| `READ_ACTIVE_CALORIES_BURNED` | The day's total from every app, which the Wear OS watch shows. |
| `READ_DISTANCE` | The day's total from every app, which the Wear OS watch shows. |
| `READ_HEALTH_DATA_HISTORY` | Your latest weight and height are often older than the 30 days Health Connect shows without it. |
| `READ_HEALTH_DATA_IN_BACKGROUND` | A sync that runs on a schedule, with the app closed, can only see another app's weights and workouts with it. |

**Asked by the watch app, on the watch**

| Permission | When, or what for |
| --- | --- |
| `READ_HEART_RATE` | The watch's heart rate sensor: heart rate, the night's heart rate variability (and, with "Daytime HRV" on, short windows by day) and the sleep estimate. |
| `READ_HEALTH_DATA_IN_BACKGROUND` | To keep recording with the watch's screen off. |
| `READ_SKIN_TEMPERATURE` | Only on a Samsung watch or a Pixel Watch, and only when you switch on skin temperature at night; on a Pixel Watch also by day, if you switch on skin temperature all day. |
| `READ_OXYGEN_SATURATION` | Only on a Samsung watch: when you switch on SpO2 at night, and when you measure your blood oxygen on the watch. |

## The Watch App's Permissions

The Wear OS app records with the watch's own sensors, so its permissions are the watch's,
asked on the wrist:

- `android.permission.health.READ_HEART_RATE` on Wear OS 6 (Android 16), `BODY_SENSORS`
  before it, with `READ_HEALTH_DATA_IN_BACKGROUND` or `BODY_SENSORS_BACKGROUND`: the heart
  rate sensor, also behind the night's HRV and the sleep estimate.
- `ACTIVITY_RECOGNITION`: the step counter.
- `android.permission.health.READ_SKIN_TEMPERATURE` and `READ_OXYGEN_SATURATION`: asked only
  when the user switches on "Skin temperature at night" or "SpO2 hourly at night" on a watch that has the
  Samsung Health Platform, which checks them per tracker, and `READ_OXYGEN_SATURATION` when the
  user starts a blood oxygen spot measurement there. On a Pixel Watch, `READ_SKIN_TEMPERATURE` alone,
  for its own skin temperature sensor, when the user switches on "Skin temperature at night". With
  "Skin temperature all day" switched on too, that sensor reads whenever the watch is worn; the minutes
  outside sleep stay on the watch, and only the sleep's reach the phone and Health Connect.
- `com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA` (Samsung's own): asked
  only when the user chooses the Samsung PPG as the night's heart rate variability source on a watch that
  has the Samsung Health Platform, which checks it for that tracker.
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` and `FOREGROUND_SERVICE_LOCATION`: a
  workout recorded with GPS on the watch, and only while it runs.
- None for the sport analysis: the accelerometer and gyroscope a run, a swim or a machine records at 50 Hz need no
  grant (`HIGH_SAMPLING_RATE_SENSORS` is for rates above 200 Hz).
- `BLUETOOTH_CONNECT`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`,
  `FOREGROUND_SERVICE_HEALTH`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `WAKE_LOCK`,
  `VIBRATE`: the link to the phone and the recording service.
- `USE_FULL_SCREEN_INTENT`: a call ringing on the phone opens its call screen on the watch,
  the move reminder after 50 minutes of sitting its card, and the phone's "Start calibration" the Pulse wave measurement (which only opens; the wearer presses start). Android refuses a call's notification
  without a full-screen intent; where the permission is not granted (Android 14 and later), Android
  shows either as a notification at the top instead, which for a call stays there.

The watch app removes the same three network permissions as the phone app.

## Bluetooth Permissions

`BLUETOOTH_SCAN` (never for location) and `BLUETOOTH_CONNECT` on Android 12 and later;
`BLUETOOTH` and `BLUETOOTH_ADMIN` on Android 11 and older, where a scan needs them (and
`ACCESS_FINE_LOCATION` there, which the phone recording below also uses on every version).

## Location Permission (phone recording, phone GPS)

`ACCESS_FINE_LOCATION` (with `ACCESS_COARSE_LOCATION`, which Android requires beside it; only the precise grant is used), asked at runtime from Settings when the user switches on "Phone records
when the watch is out of reach" (off by default; `POST_NOTIFICATIONS` is asked with it on Android
13 and later). While another app has started a training on the user's watch over OpenLink and the
watch (one that reports live figures) has been out of reach for two minutes, the phone records the rest itself with Android's
own `LocationManager` (no Google Play services, no network): distance, speed and altitude, no
heart rate. The positions are added up to those figures in memory and returned only to the app
that started the training; the track is never written to disk and no position is logged. Without
the grant nothing is recorded and the app is told `no_gps`. The summary the app gets at the end marks each such stretch with its start, end, distance and
ascent.

The same grant serves "Phone GPS for watch trainings" (off by default): for a training an app started with the phone's GPS
asked for, the phone sends its positions to that Wear OS watch over the Bluetooth link every few seconds, so the watch can
leave its own GPS off; they are kept in memory until sent (30 s at most), never logged, and go nowhere else. The watch
reads its own GPS again as soon as the positions stop. Without the grant the watch uses its own GPS.

## Location

`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION` and
`FOREGROUND_SERVICE_LOCATION`, on every release, for a Huawei band's workout: an outdoor
workout started on the band may ask for the phone's GPS. Only for a band whose "Phone GPS for
workouts" switch is on, which is off by default. Switched on, it first shows what the location is
used for (`HuaweiGpsDisclosure`: collected even when the app is closed or not in use, only while
a band's workout asks for it and when the band connects, sent only to the band), as Google Play asks of an app that uses the
location in the background; then it asks for the location, then for "Allow all the time", which
a workout started with the phone locked needs. The location is
read while the band's workout asks for it, by `HuaweiGpsService`, a location foreground
service with its own notification, and each fix goes to the band over Bluetooth and nowhere
else; none is kept. As the band connects it asks for the phone's position once: with the switch
on, `AndroidHuaweiPhonePosition` gives it the position Android last knew, or a current one found
within five seconds, as found where it is within 100 metres and otherwise rounded to about a
kilometre; nothing is kept. Below Android 12, the same location grant also serves the Bluetooth scan.

## Companion Device Permissions

`REQUEST_COMPANION_RUN_IN_BACKGROUND`, `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`
and `REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE`: install-time grants with no prompt of their
own. The user's consent is the system "Allow OpenWatch to access <device>?" dialog. The
association keeps the app alive while a watch is in range, so a file sync that runs for
minutes is not killed; for the scale, it is what lets Android wake the app for the two seconds
a weigh-in is on the air, and for a blood pressure monitor, a glucose meter or a standard
scale, it is how Android tells the app the device woke with a reading, so such a device is added
only with it. An Omron monitor is added with neither a bond nor an association: its own
protocol pairs it, and a sync dials it. The scan permission is what lets the phone hear the
monitor's broadcast count a new reading, which starts that sync with the app closed. For a Garmin watch, declining is supported: the watch is bonded and
syncs regardless. A Wear OS watch is added only with the association, because Android lets an
app start a foreground service from the background only for an associated device. OpenWatch
starts none for a watch today; the association keeps that open for a workout another app starts
on the watch. The association also lets the phone answer a call from a Wear OS watch when the calling
app's answer opens its own screen (Signal's does): Android lets an app with a companion device
association start an activity from the background in answer to what the user does on that
device, and the phone lends that right to the answer it fires. Without the association the watch
is not offered such an answer. A Wear OS watch added before this rule, or whose
association the user removed in Android's settings, shows a "Link watch" button on its device
screen.

## Notification Access

`OpenWatchNotificationListenerService` reads the phone's notifications so they can be shown
on your paired watches: a Garmin watch, and a Wear OS watch or a Huawei band whose own switch is on. The user
grants it from a system settings screen, after a disclosure in the app. What it reads is held
in memory and sent to the watches only. A Wear OS watch's dismissals, buttons and replies come
back over a Bluetooth service the phone opens while a watch is switched on for notifications,
under `BLUETOOTH_CONNECT`, which the phone already holds for the watch link. The app's `<queries>` names Galaxy Wearable and the
Pixel Watch app (both of its package names), only to warn that a Wear OS watch may show each
notification twice while one of them relays it too.

## Calendar

`READ_CALENDAR`, for the Garmin calendar glance and a Huawei band's calendar, behind a per-watch
toggle that is off by default: read only while answering a Garmin watch that asked, and for a
Huawei band the coming days of the calendar while its link is held, after each change and every
six hours. Cancelled and declined events are left out for both.

## Camera

`CAMERA`, for a Huawei band's remote shutter: asked for when the band's camera screen first
opens, from the band's panel or by the band. The camera runs only while that screen is open, and
a picture goes to the phone's gallery (Pictures/OpenWatch), nowhere else.

## OpenLink Observations

The OpenLink capability `observations` (a switch on the Connected apps screen, off until allowed)
hands a connected app five keys, read from OpenWatch's memory, no permission of the phone: `sleep.rating`
(1 to 5, the morning rating the wearer gave on the Wear OS watch, kept on the phone since no Health
Connect record holds it, the newest 400) and `sleep.alarm_set` (1 when `AlarmManager.getNextAlarmClock()`
showed an alarm at that time, else 0, from the last 30 looks of the phone's clock; no permission, and never the alarm's time),
and two for a ski day: `ascent.minute` (metres climbed in the minute) and `steps.minute` (its steps), each
lasting a minute from its start, kept on the phone since a chairlift minute has no steps and so no Health
Connect record. Only the minutes inside a ski workout (skiing or snowboarding; `SkiSports` is the one
place that decides which sports) are kept, the newest 2000. A Wear OS watch looks at its own alarm clock the
same way (no permission, no wakeup of its own: it rides on the writes of its sleep minutes, at most every ten
minutes) and sends its looks over the watch link (`SINCE al`, one `AL <time> <alarm time|->` line a look, a
week kept on the watch, the newest 200 on the phone); the phone merges them into the same `sleep.alarm_set`,
an alarm set on either clock counting, each look at its own time. The fifth key, `sleep.woke_naturally`, is the
wearer's answer to the morning question "Did you wake up by yourself?" (1 yes, 0 no; at the time it was answered,
after the wake-up; the phone keeps the newest 100 nights for 70 days in preferences, `WokeQuestionStore`). The watch asks
it as a notification and the phone as a card and a quiet notification, and an alarm that clearly rang at the wake-up
answers it with 0 without asking. No Health Connect permission is added and no Health Connect record is carried.

## OpenLink Sleep Nights

The OpenLink capability `sleep` (a switch on the Connected apps screen; a first-party app such as OpenVitals is allowed it when it connects, any other app only once asked) lets a
connected app (OpenVitals) hand OpenWatch the last 14 nights it shows, after its own choice of sleep
source and its merging: the minutes asleep, awake, in each stage and in bed, and the clock minutes
of going to bed and getting up, per date. OpenWatch keeps the newest list per app in its own private
preferences (`link_sleep_nights`), shows those nights on a Wear OS watch in place of the night it
would pick from Health Connect, and drops them when the permission is revoked, the app is blocked or forgotten (at the next sync); they are not carried to a new phone. A date the app did
not share is still taken from Health Connect. No Health Connect permission is added and no Health
Connect record is carried or written.

## OpenLink Fasting

The OpenLink capability `fasting` (a switch on the Connected apps screen; a first-party app such as OpenVitals is allowed it when it connects, any other app only once asked) lets a
connected app hand OpenWatch a fasting plan (times of fasts, a short name, meal and water reminder
times) and hear what the wearer did with the watch's timer (started a fast, broke it off, stopped the
timer). OpenWatch keeps the plan and the events not yet taken in its own private preferences
(`link_fasting`), which are not carried to a new phone, drops the plan when the permission is revoked,
and sends it to Wear OS watches. The watch shows its reminders as notifications, with the notification
grant it already asks for. No phone or Health Connect permission is added.

## Foreground Service Permissions

`FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_CONNECTED_DEVICE`, for the scale's 45-second
listening service, and `FOREGROUND_SERVICE_LOCATION`, for the phone's recording of a
user-started training whose watch went out of reach, for the phone's GPS for the watch (both above) and for a Huawei
band's workout GPS while the band asks for it (see Location). The training's service runs only while the phone records
such a training or gives the watch its positions, with an ongoing notification, and stops with the training.
Android 14 and later may refuse to start a location service from the background; the phone then
records nothing and tells the app `no_gps`. `POST_NOTIFICATIONS` goes with them. `WAKE_LOCK` keeps the phone awake for a
watch sync no scheduled job holds awake (one you tap, one another app asks for over OpenLink, one
the watch starts by announcing a recording), never for more than 30 minutes.

## Overlay Protection

`HIDE_OVERLAY_WINDOWS`, a normal permission with no prompt. While the Connected apps screen
shows, OpenWatch hides other apps' overlays (API 31 and newer) and drops touches that pass
through another app's window, so no app can draw over Allow or a capability switch.

## Removed Network Permissions

`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` and the `android.hardware.wifi`
feature are removed with `tools:node="remove"`, so no dependency can bring them back.

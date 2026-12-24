# OpenWatch Privacy Policy

Last updated: December 17, 2026

OpenWatch is a local-first Android app that pairs a Garmin, Huawei or Wear OS watch, a Xiaomi body composition scale and devices that use Bluetooth's standard health profiles, such as a heart rate strap, with your phone and writes what they record to Health Connect.

This policy applies to the OpenWatch phone app and the OpenWatch Wear OS app, both published under the package name `tech.mmarca.openwatch` by Mittetulundusühing Hale (MTÜ Hale), a non-profit association registered in Estonia, registry code 80677610.

Privacy contact: hello@hale.ngo

## Summary

OpenWatch is designed to keep health data on your device.

- No account is required.
- No health data is uploaded to OpenWatch servers. There are none.
- The phone app has no internet permission. Android itself stops it from using the network.
- No ads are shown.
- No analytics SDKs are included.
- No health data is sold or shared with third parties.
- Data travels only over Bluetooth, between the devices you pair (a watch, a scale, a strap, a bike's sensor, a foot pod or a meter) and your phone, and inside the phone to apps you connect (see "Apps You Connect On Your Phone").
- OpenWatch writes to Health Connect only what a device you paired recorded, and only after you grant the relevant Android permissions.
- OpenWatch reads from Health Connect only the few things a sync needs, listed below.

## Devices OpenWatch Talks To

OpenWatch uses Bluetooth to reach the devices you add in the app, and nothing else:

- A Garmin watch, over Garmin's own Bluetooth protocol, after you pair it in the app. Android's companion device pairing lets the app notice the watch coming into range so a sync can run on its own.
- A Huawei or Honor band or watch, over Huawei's own Bluetooth protocol, after you pair it in the app. The band and the phone agree a key then, which the phone keeps encrypted; the band is told it is set up with this phone, with no Huawei account unless you type your Huawei ID, when pairing a band used with the Huawei app or later in the band's settings, so that it needs no reset. That number is then kept on the phone, encrypted, and told only to that band. While the band is in range the app keeps a Bluetooth link to it, so the band can show your phone's notifications, ask for the weather, find your phone and control its music, and a sync reads what the band recorded. No Huawei app is involved and nothing goes to Huawei.
- A Wear OS watch running the OpenWatch watch app, over Bluetooth. The first time a phone connects, the watch asks you to allow or block it; an allowed phone's token is kept on the watch, and no other phone is answered.
- A heart rate strap, a bike's speed, cadence or power sensor or a running foot pod that uses Bluetooth's standard Heart Rate, Cycling Speed and Cadence, Cycling Power or Running Speed and Cadence profile, after you add it in the app. OpenWatch connects to it once when you add it, to see which of those profiles it has, and then only while its screen in the app is open, or while an app you allowed records with it, and reads what it measures and its battery level. It asks for no pairing and keeps no link otherwise. A bike's sensor's and a foot pod's readings (speed, distance, cadence, power) go only to that screen and to that app; OpenWatch keeps and writes none of them. You can type the wheel's circumference a speed sensor's turns are counted in; it is kept with the sensor.
- AirPods or Beats earbuds through LibrePods, a separate app, after you add them in the app. OpenWatch makes no Bluetooth connection to the earbuds: LibrePods holds their link and writes the heart rate they measure to Health Connect, and OpenWatch reads it back from there (see "What OpenWatch Reads From Health Connect"). Adding them changes nothing in Android's pairing with them.
- A blood pressure monitor, a glucose meter or a weight scale that uses Bluetooth's standard Blood Pressure, Glucose or Weight Scale profile, after you add it in the app. It is paired with your phone, and Android's companion device pairing tells the app when it wakes after a measurement; OpenWatch then connects, takes the readings it hands over (from a glucose meter, the ones it stored since the last time) and disconnects. When the device names a user, only the readings of the first user it named are kept: on a device several people share, the others' readings are left out.
- An Omron X2+ Connect or M2+ Connect blood pressure monitor, over Omron's own Bluetooth protocol, after you add it in the app while its display blinks `-P-`. The monitor and the phone agree a key then, which the monitor keeps as its one registered app and the phone keeps encrypted; a sync connects with it, reads the monitor's memory (thirty readings at most), sets the monitor's clock from the phone's when it is off, and disconnects. Between syncs the phone listens for the monitor's own Bluetooth broadcast, which carries a count of its readings and no reading: when the count moves, a sync follows, with the app closed too. Android is asked for no pairing and no association; a pairing with the monitor made in Android's own Bluetooth settings is removed when you add it, because the monitor refuses the app otherwise.
- A Xiaomi Body Composition Scale S400 or S400 Pro. The scale broadcasts each weigh-in; OpenWatch decodes the broadcast with the key you take from your Xiaomi account and type into the app. The key is stored in the app's private preferences and is used for nothing else.

The app asks for Bluetooth and, on Android 11 and older, the location permission, because Android requires them to scan for and connect to Bluetooth devices. Where the phone app holds the location permission, a Garmin watch that asks for the phone's position is given the last one Android already has, and a Huawei band whose "Phone GPS for workouts" switch you turned on is sent the phone's GPS position once a second while an outdoor workout started on the band asks for it, and the phone's position once as the band connects and asks for it (see "Watch Features On The Phone"). OpenWatch keeps no location history.

If you switch on "Phone records when the watch is out of reach" (Settings, off by default), OpenWatch asks for the precise location. Only while another app has started a training on your watch and the watch has been out of reach for two minutes, the phone reads its own GPS (Android's location service, no network) and adds the positions up to distance, speed and altitude in memory, with an ongoing notification. Those figures go only to the app that started the training, over OpenLink; the positions themselves are not stored, logged or sent anywhere. The summary the app gets at the end of the training marks each such stretch (start, end, distance, ascent).

If you switch on "Phone GPS for watch trainings" (Settings, off by default) and an app starts a training on your Wear OS watch with the phone's GPS asked for, the phone reads its own GPS for the length of the training, with an ongoing notification, and sends the positions to your watch over the Bluetooth link, so the watch can leave its GPS off. The phone holds them in memory until the watch has them (30 seconds at most) and neither stores nor logs them; the watch uses them as it uses its own, for the workout's distance, speed and route, which it keeps and hands back as for any workout it records.

## What OpenWatch Writes To Health Connect

What a paired device recorded, when you sync it or when a sync runs on a schedule you chose:

- From a Garmin watch: activities with their route and sensor samples, steps, distance, floors climbed, calories, heart rate, resting heart rate, heart rate variability, oxygen saturation, respiratory rate, VO2 max, basal metabolic rate, sleep, the weight a Garmin scale relays through the watch, and the drinks you log in the watch's hydration widget.
- From a Wear OS watch: heart rate, steps (with their cadence and an estimate of the calories walking cost), floors and elevation gained recorded on the watch, an estimated sleep session per night, the night's resting heart rate and, where the watch can measure it, heart rate variability, and workouts recorded on the watch with their route, distance, calories, kilometre laps and heart rate figures, and for a walk or run with a route an estimated VO2 max. Unless you switch it off, the breathing rate at night; if you switch them on, skin temperature at night on a Samsung watch or a Pixel Watch, and blood oxygen at night on a Samsung watch. Skin temperature is written as the difference from your own usual night. What you log on the watch by hand (water, weight, blood pressure, body fat, blood oxygen, breathing rate, body temperature, blood glucose, height, a breathing session) and what you measure on it on the spot (heart rate, heart rate variability, and on a Samsung watch blood oxygen and a body composition, as its body fat, lean body mass and body water) are written as entries.
- From a Huawei band: steps, distance, active calories and heart rate by the minute, resting heart rate, oxygen saturation, sleep with its stages, heart rate variability, workouts recorded on the band with their route, heart rate, speed and the band's VO2 max estimate, from a watch with a cuff each blood pressure reading, with the pulse it counted as a heart rate, and, from a watch that records them, ECGs with their trace and the watch's average heart rate, and the band's own checks of your heart rhythm.
- From a heart rate strap: the heart rate it measured while OpenWatch was connected to it, one record per minute.
- From a blood pressure monitor: each reading's systolic and diastolic pressure, and the pulse it measured as a heart rate. From a glucose meter: each blood glucose reading, with where the sample came from and how it stood to a meal when the meter says so; a check with control solution is not written. From a weight scale on the standard profile: each weight.
- From an Omron blood pressure monitor: each reading taken since you added the monitor, as its systolic and diastolic pressure and the pulse it measured as a heart rate. What the monitor held before you added it is written only if you ask for it on the monitor's screen, and a reading its clock could not date is never written. What the monitor flags on a reading (an irregular pulse, movement during the measurement, a loose cuff) has no place in a Health Connect record and stays in OpenWatch.
- From the scale: weight and heart rate as the scale measured them, and the body fat, lean mass and body water the app estimates from the scale's measurement and your body profile.

Each record names OpenWatch as its source. Records OpenWatch wrote can be deleted from Health Connect's own settings at any time. Records written by other apps are never changed.

## What OpenWatch Reads From Health Connect

OpenWatch is not a dashboard; it shows no history. It reads, with your permission:

- Your weight and height, to estimate body composition from the scale and to let the Wear OS watch app estimate calories.
- Heart rate, resting heart rate, sleep and exercise sessions: to leave alone a day another source already covers (and a night, if you switch off writing the watch's sleep beside other apps), to keep a workout's calories from being counted twice, to work out a workout's energy and its other figures (the time in heart rate zones, the training load, VO2 max, the heart rate recovery), and to send the watch what it needs for its own display, such as your heart rate zones.
- Each day's active calories and distance, from every app, with the last week's nights, resting heart rates and each night's skin temperature against your baseline (the figure the phone writes to Health Connect): sent to the Wear OS watch after a sync, so the watch app shows them. They are kept on the watch for two weeks and go nowhere else.
- Records older than 30 days, only to find your latest weight and height when they were entered longer ago than that.
- The heart rate LibrePods writes from AirPods or Beats earbuds you added: only LibrePods' own records, read about every ten seconds while the earbuds' screen in the app is open or an app you allowed records with them, and handed to that app as the earbuds' live heart rate. OpenWatch keeps none of it and writes none of it again.

Background reading is used only for a scheduled sync, and for the earbuds' heart rate while an app you allowed records with them.

## Every Health Data Type

The complete list, by Health Connect permission. The app shows the same list under Settings, "What OpenWatch reads and writes", and Health Connect opens it from its own permission page.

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

## Watch Features On The Phone

If you switch them on, and only then:

- **Notifications.** With notification access granted, OpenWatch forwards your phone's notifications to your watch, title and text, except those of the apps you switch off in the app. A notification its app marks secret, or whose channel you set not to show on the lock screen, is never forwarded; one whose channel you set to hide sensitive content on the lock screen goes as its title, or the app's public version, unless you turn that off. The phone's Do Not Disturb is respected. A Huawei band is also sent the posting app's name and icon after its first notification, to show beside it. A Wear OS watch gets them only when you switch them on for that watch; it shows them as its own notifications, which the watch's system holds in memory, a call ringing on the phone also as a call screen that holds the caller's name in memory while it rings, and the watch app writes none of their text to storage. What you do on a Wear OS watch with one of them, a dismissal, a button or a reply you speak or type, goes back from the watch to your phone over Bluetooth, to the app that posted the notification; neither the watch app nor the phone app stores it. They are held in memory while they are shown and are never written to storage or sent anywhere else.
- **Calendar.** With calendar permission granted, upcoming events are sent to a Garmin watch's calendar view, and the coming days of your calendar to a Huawei band's calendar while it is connected, without cancelled or declined events. The phone keeps only what it last sent a band, in memory, to send the next time just what changed.
- **Phone GPS for a Huawei band's workout.** With location permission granted ("Allow all the time" for a workout started with the phone locked), the phone's position goes to the band once a second while an outdoor workout started on the band asks for it, so the band records its route. A notification shows while it does. As the band connects it asks for the phone's position once, as it asks the Huawei app; with the switch on it is given the position Android last knew, or one found within a few seconds: as found where it is within 100 metres, otherwise rounded to about a kilometre. Positions go only to the band and are not kept.
- **Camera remote.** With camera permission granted, a Huawei band's camera app can take a picture with your phone's camera while OpenWatch's camera screen is open. The picture is saved to your phone's gallery (Pictures/OpenWatch) and sent nowhere.
- **Music.** The title, artist and album of what your phone is playing are sent to the watch for its music controls. Nothing is stored.
- **Navigation.** If you use the CoMaps app, its turn-by-turn guidance can be shown on a Garmin watch. OpenWatch reads the guidance from CoMaps and passes it on; it keeps none of it.
- **Weather.** Weather another app broadcasts on the phone can be passed to the watch. OpenWatch fetches no weather itself.
- **Find my watch, alarms, watch settings, watch faces, a photo face's picture, saved locations, routes to follow, music files, a satellite data package for a Huawei watch's GPS.** Sent to the watch at your request. The satellite data comes from a package you import or from OpenBridge, a separate app of ours that downloads public data and, only if you turn that on there, Huawei's satellite predictions from Huawei; OpenWatch asks OpenBridge for it on the phone and sends nothing to it. For a Huawei band, the settings include your height, weight, age and sex from your body profile, your step goal, units, language and date format, so its distance and calorie figures match yours.

## The Wear OS Watch App

The watch app records with the watch's own sensors and keeps what it records on the watch until the phone collects it, and what you log on it (a glass of water, a weight, a blood pressure, a body fat, a blood oxygen, a breathing rate, a body temperature, a blood glucose, a height, a breathing session) or measure on the spot, for a month. It keeps the figures the phone sends it for your last two weeks (sleep, resting heart rate, active calories, distance), to show them, and the weight, height, birth year and sex of your body profile, which the phone sends for a workout's figures and a body composition. Like the phone app, it has no internet permission. It asks, on the watch:

- The heart rate sensor (Android's body sensors or heart rate permission, and its background form), for heart rate, the night's heart rate variability (and, with "Daytime HRV" on, short windows by day) and the sleep estimate.
- Physical activity, for steps.
- Location, only while you record a workout with GPS on the watch, for its route.
- On a Samsung watch, and only if you switch the option on: skin temperature and blood oxygen at night; and blood oxygen when you measure it on the spot. For these, and optionally for heart rate, the watch app asks the health service Samsung ships on the watch for the reading. OpenWatch sends nothing to Samsung.
- On a Pixel Watch, and only if you switch the option on: skin temperature at night, read from the watch's own skin temperature sensor; and, only if you also switch on skin temperature all day, while you are awake and wear the watch. The phone receives only the minutes the watch counts as sleep: those it records while it holds for sleep, and the quiet minutes before a hold it starts by itself at night. The other readings stay on the watch for its own screens. OpenWatch sends nothing to Google.
- On a Samsung watch, Samsung's access to additional health data (`READ_ADDITIONAL_HEALTH_DATA`, Samsung's own permission, not Android's), only when you choose one of these: the Samsung PPG as the source of the night's heart rate variability; an ECG, which is shown with its heart rate and a description of its rhythm and kept, with its trace, as described below; a body composition, for which the watch hands your body profile to Samsung's health service on the watch for that measurement only, and keeps the body fat, lean body mass and body water (the last two only for a phone that knows them) until the phone writes them to Health Connect. All three run on the watch; nothing goes to Samsung's servers.
- Bluetooth, to answer the phone you allowed and to send it what you do on its notifications, and notifications, for its own status and to show your phone's notifications when you switch that on for the watch, with full-screen notifications for a call ringing on your phone, whose screen shows the caller, for the watch's own reminder to move, and for the screen the phone's cuff-comparison request opens.

## Local Storage

Health Connect is the source of truth for every record it has a type for. OpenWatch also keeps, in its private storage on your device:

- App preferences: the paired devices, the sync schedule, the notification apps you chose, your body profile, the scale's key, and the acknowledged prompts.
- A small database of the watch measurements Health Connect has no record type for (such as stress, Body Battery and sleep scores from a Garmin watch, and stress, sleep score, mood, sleep apnea risk, altitude and the checks of the heart rhythm from a Huawei band), shown on the watch's data screen.
- The running dynamics your Wear OS watch worked out after a run (cadence, step-time variability, estimated ground contact and flight time, wrist impact, arm swing and carriage, left/right balance), a row per minute; Health Connect has no record type for them. They go with the watch when you remove it.
- The ECGs you recorded on your Wear OS watch: each one's trace (30 seconds of voltage from your fingertip and wrist, its shape kept and its height scaled to draw, so it is not a calibrated measurement), its heart rate and the description of its rhythm; Health Connect has no record type for an ECG. The ECGs of a Huawei watch are kept the same way, their trace in the millivolts the watch measured. They go with the watch when you remove it.
- Only if you switch on the Pulse wave log on your Wear OS watch (off by default): every 15 minutes in the daytime, while your arm is still, the watch reads its raw pulse light for 30 seconds and keeps a few numbers about the shape of the pulse (its rise time, width and interval, the quality of the reading and how still the arm was), never the light signal itself. The watch keeps four weeks of them and the phone stores what it collects in its private database. They are not written to Health Connect, not shown and not handed to another app; they are a basis for a later comparison with a blood pressure monitor you own. You can also start one 60-second window yourself from the watch's Measure list ("Pulse wave", sitting still), which works with the log off and is kept the same way, marked as asked for. When you have an Omron monitor added, the phone pairs each of its new readings (time, systolic, diastolic, pulse; not one the monitor flagged for a moving body or a loose cuff, and not one taken before you added it) with the pulse-wave window nearest in time, when there is one close enough, and keeps the pair, with that window's numbers, in its private database, to count how many readings have a window beside them (three make a calibration, valid for 30 days). Nothing estimates or shows a blood pressure from them. A debug build of the app also writes them, with only the hour of day and no date, to a file in its private storage that nothing sends anywhere.
- Sync cursors and file watermarks, so a sync fetches only what is new.
- Readings a device handed over that Health Connect has not taken yet (a permission missing, sync paused), kept until they are written or you remove the device.
- A Huawei band's key, encrypted, what it said it can do, and the settings you chose for it. They go with the band when you remove it.
- An Omron monitor's memory as last read, thirty readings at most, each with what the monitor flagged on it and whether it was written; and the key the monitor and the phone agreed. They go with the monitor when you remove it.
- The drinks a Garmin watch's hydration widget logged in the last fortnight, by day, so the widget can show the day's total; they go with the watch when you remove it.

The Wear OS watch app keeps a week of sensor readings and a month of recorded workouts in its own private storage on the watch, whether or not the phone has collected them, and deletes them after that. With Running dynamics on (the default), a run or treadmill workout also records the watch's accelerometer and gyroscope to a file on the watch; when the workout ends, the watch works out the run's dynamics from it, keeps those a month, and deletes the file. The raw motion never leaves the watch. An ECG recorded on the watch is kept there a month with its trace, for the phone to collect.

OpenWatch opts out of Android's cloud backup. When you move to a new phone, Android can copy the app's data across; from version 0.4.1 the scale's key, the Wear OS link tokens and the list of apps you allowed stay behind, so the new phone asks for them again. From the same version the scale's key and the link tokens are kept encrypted, on the phone and on the watch, under a key held by the device's Android Keystore; an Omron monitor's key is kept the same way, so on a new phone the monitor is added again. The watch app keeps all its data on the watch. The phone app's manifest removes inherited Android network permissions, including `INTERNET`.

## Diagnostics

OpenWatch sends no reports by itself. What it logs stays in Android's own log on the device. The release builds of the phone app and the watch app log counts, types and reasons, never a value, a record's time, a name or a device address. Debug builds can also log a reading with its time, for diagnosis; a log reaches no one unless you export it yourself.

The watch app can say what the watch is built of: its maker, model and Android version, the app's version, the list of its sensors (each one's type, name, maker, buffer size and whether it wakes the watch), which of them the app listens to and how, and whether the watch has a vendor's own sources. The watch shows it under **Settings › This watch**, and the phone can ask the watch for it and show it to you. It holds no reading, no time, no setting and no permission, and nothing that names you or this one watch: no Bluetooth name or address and no serial number. It goes nowhere unless you copy or share it yourself, for example with a report of a watch OpenWatch does not record well on.

The phone app can say what the last syncs of a Garmin watch did, under **Sync details** on the watch's device screen: the watch's product number and software version, what it announced and when, what it listed, which files came across and how each sync ended, with the app's version and the Android level. Files are named by their type code and number. It holds no reading, no date or size of a file, no error text, and nothing that names you or this one watch: no Bluetooth name or address and no serial number. It is kept in memory while the app runs, the newest 300 lines, and never written to storage. It goes nowhere unless you copy or share it yourself, for example with a report of a sync that left something out.

It can say the same of a Huawei band, under **Sync details** on the band's device screen, of a pairing with one that did not finish, under **Show what happened**, and of a watch's satellite data updates, under **Satellite data details**: the band's model and software version, what it says it can do, each message to and from it by its command and size, how many entries each part of a sync brought and how each sync, setting and pairing ended, which kind of satellite data a watch asked for and how long OpenBridge took to make it, each line with the time it happened, with the app's version and the Android level. It holds no reading and nothing that names you or this one band: no Bluetooth name or address, no serial number and no Huawei ID. An error is named by its kind, or by the Bluetooth link's own short reason with its status code. It covers every Huawei band you added and keeps the newest 2,000 lines, in a file in the app's own storage so that a restart or a crash does not lose what led to it. The file is left out of Android's backup and is deleted with the app's data. It goes nowhere unless you copy or share it yourself, for example with a report of a band whose altitude never shows.

## Apps You Connect On Your Phone

Other apps on the same phone can ask to use OpenWatch through OpenLink, an interface that
works only inside the phone. OpenVitals is the first. Nothing travels over a network.

- OpenVitals, signed by the same developer, is connected without asking. Any other app
  waits until you allow it on OpenWatch's Connected apps screen, and you can block or
  forget an app, or switch off any one thing it may do, at any time.
- What a connected app can be allowed: your body profile (birth year, sex, height,
  weight), shared both ways so you enter it once; the list of your watches and scale with
  their battery, last sync and how it ended, and a request to sync one; your daily goals (steps, active
  energy, water), shared both ways and sent to your Wear OS watch for its rings, and the water
  goal to a Garmin watch's hydration widget; your choice of metric or imperial units, which
  OpenWatch's screens then follow; keeping your watch streaming while the app records an activity,
  or having your Wear OS watch record the workout itself, with its route where the watch has GPS
  and you granted the watch app location, which OpenWatch then writes to Health Connect; the
  watch's heart rate and steps while it does, and the readings of a strap, a bike's sensor or a
  foot pod you added; and, once a workout the watch recorded for the app
  ends, its summary: the time in each heart rate zone with the zones' bounds, its training load
  (TRIMP) and how far your heart rate fell one and two minutes after the stop. The route itself
  goes to Health Connect only, never to the app. For a workout against an earlier one, the app
  hands that workout's route, times, heart rate and estimated power to OpenWatch, which passes
  them to the watch and keeps them in memory only, as the watch does. And your runs' dynamics, the figures above a
  minute each, which the app may read for the last 90 days. And, as a permission of its own, the ECGs you recorded on your Wear OS or Huawei watch with their traces, heart rate and rhythm description, for the last 90 days.
- A connected app can also be allowed (`sleep`) to hand OpenWatch the last 14 nights it shows: minutes asleep, awake, per stage and in bed, and the clock minutes of going to bed and getting up, per date. OpenWatch keeps them in its own private storage, shows them on your Wear OS watch instead of the night it would pick from Health Connect, and forgets them when you switch the permission off (they are not carried to a new phone).
- A connected app can also be allowed (`fasting`) to hand OpenWatch a fasting plan: the start and end times of fasts, the plan's short name, and times to remind you of a meal or of water. No food, weight, calorie or health figure is part of it. OpenWatch keeps it in its own private storage, shows it on your Wear OS watch, and hears from the watch when you start or break off a fast or stop the timer, which it passes to the connected app. The plan is forgotten when you switch the permission off (neither it nor those events are carried to a new phone).
- And, as a permission of its own (`observations`), two things OpenWatch noted that Health Connect cannot hold: the sleep rating (1 to 5 stars) you gave on your Wear OS watch, with its time, and, each time OpenWatch looked, whether an alarm was set on your phone, with the time it looked (never the alarm's time). OpenWatch keeps up to 400 ratings and the last 30 looks on the phone, in its own private storage, and, for a day of skiing or snowboarding, the metres climbed and the steps of each minute of that workout (up to 2000 minutes, none of any other sport); the app may read what is kept.
- A connected app can also be allowed to hand OpenWatch its elevation tiles: public terrain
  data, heights on a grid, which OpenVitals holds if you imported some there. OpenWatch keeps a
  copy in its own storage and replaces the altitudes a Garmin watch or a Huawei band recorded with the tiles'
  where they cover the whole route. The tiles say which regions you have tiles for, nothing
  else. They go one way, to OpenWatch, and the copy is deleted when the app stops sharing them,
  is removed, or you switch this off for it.
- An app allowed to see your devices also hears when OpenWatch wrote new data to Health
  Connect: which kinds of record (for example heart rate or weight) and the time they cover,
  never a value, so it knows when to read Health Connect again. The kinds alone say what your
  devices measured, which is why only an app you allowed to see your devices hears them.
- An app allowed to record workouts can also tell OpenWatch where a workout it records stands,
  about once a second: the time, distance, speed, calories, ascent and descent. OpenWatch shows
  them on a Huawei band that can display a phone's workout, and keeps none of them. The band keeps
  the workout as one of its own; OpenWatch leaves that copy out of Health Connect, since the app
  records the workout.
- Live readings go only to the app that asked for them, while its recording runs, and are
  not stored by OpenWatch, but for a strap's heart rate, which it writes to Health Connect as
  above and tells the app so, so the app writes no second copy. The heart rate of earbuds read back from Health Connect goes only to
  an app that Health Connect itself lets read heart rate. While they flow, OpenWatch shows a notification naming the app. Notifications, calendar events, music, locations and the scale's
  key are never shared.

## Data Sharing

OpenWatch does not sell, rent, transfer, or share your health data with third parties.

OpenWatch does not include advertising SDKs or analytics SDKs.

## Data Retention And Deletion

Health data in Health Connect is controlled by your device and Health Connect settings. Records OpenWatch wrote there stay after you uninstall the app; you can delete them from Health Connect's own settings at any time.

Removing a watch, the scale or another device in the app deletes its local data and forgets its pairing. You can revoke OpenWatch permissions at any time from Android Settings or Health Connect settings. You can delete all local OpenWatch data by clearing the app's storage in Android settings or uninstalling the app.

## Security

OpenWatch relies on Android and Health Connect permission controls to protect access to health data. Its local data sits in app-private storage, which other apps cannot read. The link to a Wear OS watch runs over a paired, encrypted Bluetooth connection and answers only the phone you allowed on the watch.

Because OpenWatch works locally and does not upload health data, there is no OpenWatch cloud account or cloud health-data store.

## Children

OpenWatch is not directed to children and is not designed for child-directed use.

## Changes To This Policy

This privacy policy may be updated when OpenWatch changes how it accesses, uses, stores, or shares data. The "Last updated" date above will be changed when this policy is updated.

## Contact

For privacy questions, contact:

hello@hale.ngo

# Supported devices

> **Status:** Current state, 2026-12-14. Experimental.
> **Audience:** Users choosing or checking a device, and testers.
> **Related:** [Watches](watches.md), [Install the watch app on a Wear OS watch](../how-to/wear-os-sideload.md).

OpenWatch talks to seven kinds of device. A device of a supported kind usually works even if nobody has tried that exact model yet; the tables say which models someone has actually used, and where the report comes from. Tried a model that is not listed, or one that misbehaves? Open an issue with the model, its software version and what worked.

**Status:**

- **Tested**: used by a developer or reported working by a user, with the features named.
- **Reported**: a user report covers part of it; the rest is untried.
- **Expected**: the device's kind is supported and OpenWatch recognises it, but no one has reported on this model yet.

## Wear OS watches

The OpenWatch watch app runs on Wear OS 3 or later (Android 11, API 30). The phone finds a watch by its name (Galaxy Watch, Pixel Watch, TicWatch, OnePlus Watch) or, for any other name, once the OpenWatch watch app runs on it. The Samsung sources (heart rate and HRV from the Samsung Health Platform, skin temperature and SpO2 at night) exist on Samsung watches only.

| Watch | Wear OS | Status | What was checked | Source |
|---|---|---|---|---|
| Samsung Galaxy Watch7 (SM-L310) | Wear OS on Android 16 | Tested | Everything the watch app records, the Samsung sources, sleep, a week of power measurements (below) | Developer |
| Samsung Galaxy Watch8 | Wear OS on Android 16 | Tested | Sideloading, pairing with a phone that never ran Galaxy Wearable, recording, sync | Developer |
| Samsung Galaxy Watch 6 | | Tested | Recording and sync; about 30% battery per night since 0.4.1 | [#37](https://github.com/Hale-MTU/OpenWatch/issues/37) |
| Samsung Galaxy Watch 5 | | Tested | Recording, sync and sleep | [#5](https://github.com/Hale-MTU/OpenWatch/issues/5), [#9](https://github.com/Hale-MTU/OpenWatch/issues/9) |
| Mobvoi TicWatch Pro 5 | Wear OS 4 | Tested | The tiles | Developer |
| OnePlus Watch 2R | Wear OS 5 (Android 14) | Reported | Found by the phone and connected since 0.5.0 ([#77](https://github.com/Hale-MTU/OpenWatch/pull/77)); background sync and battery not yet reported | [#76](https://github.com/Hale-MTU/OpenWatch/issues/76) |
| Google Pixel Watch | | Expected | Recognised by name; a test is under way | [#76](https://github.com/Hale-MTU/OpenWatch/issues/76) |

### Reporting a watch

A watch that is not in the table, or one that records badly, is easiest to help with its hardware report: what the watch says it is built of. On the phone, open the watch's device screen and tap **Read from the watch** under **Watch hardware report**. The phone shows the whole text before anything leaves it; **Copy** or **Share** it into the issue. It holds the watch's maker, model and Android version, the watch app's version, every sensor with its buffer size and whether it wakes the watch, and which sensors the watch app listens to and how. It holds no reading, no time, no setting, and nothing that names you or the watch (no Bluetooth name or address, no serial number). The watch shows the same under **Settings › This watch**. Not yet tried on a watch.

### Expected battery use

Measured on a Galaxy Watch7 (SM-L310, about 300 mAh) with the debug build of 0.5.0, from 2026-11-20 to 2026-11-26, using the watch app's measurement protocol (`scripts/wear-debug-report.py`). Each figure is how fast the **whole watch** drained in that state, not only OpenWatch: the watch face, the system and other apps are in it too. Only states recorded for at least five hours are listed.

| State | Heart rate from | Battery per hour | Recorded |
|---|---|---|---|
| Day, screen off, watch at rest | Samsung platform | 1.8% (5.5 mAh) | 47 h |
| Day, screen off, watch at rest | Sensor | 1.5% (5.4 mAh) | 17 h |
| Day, screen off, on the move | Samsung platform | 2.8% (7.1 mAh) | 23 h |
| Day, screen off, on the move | Sensor | 3.6% (8.1 mAh) | 9 h |
| Night, sleep recorded with the wake lock | Samsung platform, with skin temperature, SpO2 and HRV | 4.5% (12.5 mAh) | 23 h |
| Night, sleep recorded with the wake lock | Sensor | 3.6% (10.1 mAh) | 14 h |

What that means in a day: an eight-hour night costs about 30% to 36%, and a day with the screen mostly off about 2% to 3% an hour on top of the time the screen is on. The Galaxy Watch 6 report (about 30% a night) agrees.

**At "watch at rest"** the watch lies still and Android lets the processor sleep (Doze); **on the move** it is worn and moving, so the processor wakes more often. **Night** is while the watch keeps every sleep minute (bedtime mode, or once it sees you falling asleep), which holds the processor awake.

Not yet measured: the power-save heart rate (about every 10 minutes by day), and the synced wake-ups that keep sleep minutes without a lasting wake lock. Both are meant to cost less; numbers will follow once a week of each is recorded. To measure your own watch, install the debug build and run `python3 -I scripts/wear-debug-report.py --serial <watch address>`.

## Garmin watches

OpenWatch speaks Garmin's own Bluetooth protocol and asks each watch what it can do, so any recent Garmin watch is expected to pair and sync. What a model offers (live heart rate, the settings tree, find my watch) depends on the watch.

| Watch | Status | What was checked | Source |
|---|---|---|---|
| Garmin Fenix 6X | Tested | Sync, notifications, calendar and weather on the watch; Cyrillic calendar titles show as "????" | [#81](https://github.com/Hale-MTU/OpenWatch/issues/81) |
| Garmin Venu SQ | Reported | Syncs; the watch records no sleep stages of its own | [Watches](watches.md) |
| Garmin Instinct (first generation) | Reported | Syncs; reports no settings tree, so only its alarms can be changed | [Watches](watches.md) |
| Garmin Edge bike computers | Expected | Recognised as a bike computer: live sensor readings during a ride | [Watches](watches.md) |

## Huawei bands and watches

OpenWatch speaks Huawei's own Bluetooth protocol and asks each band what it can do, so a band or watch of the same protocol is expected to pair and sync; what a model offers (sleep stages, stress, HRV, watch faces, the phone's GPS) depends on the band. No Huawei app or sign-in is used, and no Huawei app may run beside OpenWatch: a band keeps one phone app.

| Band or watch | Status | What was checked | Source |
|---|---|---|---|
| HUAWEI Band 11 | Tested | Pairing over Classic Bluetooth (found in pairing mode or already paired with Android), the setup the band waits for, the held link, notifications, weather, settings | Developer |
| HUAWEI Band 2, 2 Pro, 3, 3 Pro, 3e, 4, 4 Pro, 4e, 6, 7, 8, 9, 10, 11 Pro | Expected | Recognised by name; untried | |
| HUAWEI WATCH FIT, WATCH GT, WATCH GT 2e | Expected | Recognised by name; untried | |
| Honor Band 3, 4, 5, 6, Honor Watch | Expected | Recognised by name; untried | |
| HUAWEI WATCH D2 | Tested | Pairing with its Huawei ID and no reset, already paired with Android; blood pressure readings, those of a 24-hour measurement too, with no Huawei app on the phone; the pulse of a reading not checked | [#181](https://github.com/Hale-MTU/OpenWatch/issues/181) |
| HUAWEI WATCH D3 | Expected | Recognised by name in pairing mode, or once paired with Android; blood pressure read as a WATCH D3 is known to send it; untried | [Watches](watches.md#huawei-bands) |

Not supported: Honor Band 7, 9 and 10 (another service and pairing), Huawei earbuds, and a firmware update of the band.

To add one: put the band in pairing mode (a new or reset band shows it on its screen), then in OpenWatch, Home, Pair a watch, pick it. OpenWatch pairs it with Android and then with the band; nothing needs typing. A band paired with another phone must be reset first (on the band: Settings, System, Reset). One used with the Huawei app can be reset too, or keep what it holds: stop the Huawei app, then type your Huawei ID in the pairing's optional Huawei ID field, or afterwards under the band's Band settings, Huawei ID (see [Watches](watches.md#huawei-bands)).

## Scales

| Scale | Status | What was checked | Source |
|---|---|---|---|
| Xiaomi Body Composition Scale S400 | Tested | Every weigh-in saved with the app open or closed, with the key from the Xiaomi account | Developer |
| Xiaomi Body Composition Scale S400 Pro | Expected | Same broadcast as the S400 | |
| A scale on the Bluetooth Weight Scale profile | Expected | See below | |

## Omron blood pressure monitors

The Omron monitors that keep their readings behind Omron's own encrypted protocol, not the standard Blood Pressure profile. OpenWatch becomes the monitor's one registered app: the Omron app stops syncing with it until you pair that again. It works the other way too: pair the monitor with the Omron app or another phone, and OpenWatch's next sync says to pair it again.

| Monitor | Status | What was checked | Source |
|---|---|---|---|
| Omron X2+ Connect (HEM-7188T1) | Tested | Pairing, and each new reading saved with its pulse on a sync; the monitor's clock set from the phone | Developer |
| Omron M2+ Connect (HEM-7188T1) | Expected | The same model under another name | |

To add one: in OpenWatch, Home, Other devices, Add; then hold the monitor's Bluetooth button until its display blinks `-P-`, pick it in the list and pair while it still blinks. Do not pair it in Android's own Bluetooth settings: the monitor then refuses the app, and OpenWatch removes such a pairing when you add the monitor.

A reading reaches Health Connect soon after you take it, with the phone in range and its Bluetooth on: the monitor's own broadcast says it holds a new one, and OpenWatch connects, reads it and disconnects, with the app closed too. On Android 11 and older, with the phone idle, Android may hold that sync back for a while. Sync monitor on the monitor's screen reads it at once. There is no sync schedule for a monitor; the switch "Sync when a reading is taken" on its screen turns the automatic sync off, and the monitor is then read only when you tap Sync monitor. A sync saves only readings taken after you added the monitor. Those it held before can be saved from its screen (Save earlier readings), each at the date the monitor gave it; a reading it took before its clock was ever set has no date and is not saved. The monitor keeps thirty. What the monitor flags on a reading (an irregular pulse, movement, a loose cuff) is shown with the monitor's last readings in OpenWatch, since Health Connect has no place for it.

## Standard Bluetooth devices

Devices on the Bluetooth standard health profiles are supported as one kind, whatever the brand: a heart rate strap (Heart Rate profile), a bike's speed and cadence sensor (Cycling Speed and Cadence profile), a power meter (Cycling Power profile), a running foot pod (Running Speed and Cadence profile), a blood pressure monitor (Blood Pressure profile), a weight scale (Weight Scale profile) and a glucose meter (Glucose profile). One model has been reported so far, the Amazfit Helio Strap.

A strap, a bike's sensor and a foot pod are sensors: adding one looks once at which of those four profiles it has (a power meter may also be a speed sensor, a strap a foot pod), and it is read while its screen is open or an app records with it over OpenLink. A recording in OpenVitals takes all of them: the strap's heart rate, which OpenWatch also writes a minute at a time, so OpenVitals writes no copy; and a bike's speed, the distance its wheel turns, its cadence and power, and a foot pod's speed and steps a minute, which OpenVitals writes with the workout. A recording follows only the sensors its workout reads: a run leaves a power meter alone, a ride a foot pod. A speed sensor's screen has the wheel's circumference (2,100 mm unless you type another); a change counts from the next turn. A Wahoo TICKR X counts each foot's fall twice, so its count is halved.

A watch or band that can broadcast its heart rate (an Amazfit Helio Strap, for one) is added the same way, under Other devices and not under Pair a watch, and only while it broadcasts. The Helio Strap in the report broadcast all the time and was found with no change in Gadgetbridge. If yours is connected to Gadgetbridge and is not listed, try two of its connection settings there: **3rd party realtime HR access** and **Visible while connected**.

| Device | Status | What it gives |
|---|---|---|
| Amazfit Helio Strap | Tested | Live heart rate on its screen and in a workout OpenVitals records, beside Gadgetbridge ([#188](https://github.com/Hale-MTU/OpenWatch/issues/188)) |
| Another heart rate strap | Expected | Live heart rate, one Health Connect record a minute while it is collected |
| Speed and cadence sensor | Expected | Live speed, wheel distance and crank cadence, to the app that records |
| Power meter | Expected | Live power and crank cadence, to the app that records |
| Running foot pod | Expected | Live speed and steps a minute, to the app that records |
| Blood pressure monitor | Expected | Each reading, when the monitor wakes |
| Weight scale | Expected | Each weigh-in, when the scale wakes |
| Glucose meter | Expected | Each reading, when the meter wakes |

## AirPods and Beats through LibrePods

Earbuds that measure heart rate, read through [LibrePods](https://github.com/kavishdevar/librepods), the free app that speaks Apple's accessory protocol on Android. OpenWatch makes no link to the earbuds: LibrePods holds it and writes each heart rate the earbuds measure to Health Connect, a reading a second while its heart rate is on, and OpenWatch reads those records back as the earbuds' live heart rate. It writes nothing: the records stay LibrePods'.

| Earbuds | Status | What was checked | Source |
|---|---|---|---|
| AirPods Pro 3 | Tested | Live heart rate on the earbuds' screen and in an OpenVitals workout, with LibrePods 2.0.0-alpha.4 on Android 17 | [#171](https://github.com/Hale-MTU/OpenWatch/pull/171) |
| Powerbeats Pro 2 | Expected | The same, if LibrePods reads their heart rate | |

To add them: install LibrePods, connect the earbuds in it and turn on its heart rate and its Health Connect access. Then in OpenWatch, Home, Other devices, Add: earbuds already paired with the phone are listed by their name. Their screen shows the heart rate while it is open, and asks Health Connect for the heart rate read and the background read the first time. OpenWatch keeps no reading of theirs, so their row on Home says to open them to see it, as a strap's does.

An app that records over OpenLink, such as OpenVitals, gets the earbuds' heart rate like a strap's, about ten seconds late, since OpenWatch reads Health Connect about every ten seconds. It shows it and counts it in the workout's figures, but writes no copy: the workout's heart rate in Health Connect is LibrePods' records. A strap or a watch that streams as it measures goes first. The heart rate reaches only an app that Health Connect lets read heart rate itself.

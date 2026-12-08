# Research: which Pixel Watch 5 sensors an app can read

**Status: research record, checked on a Pixel Watch 5 (LTE, Wear OS 7 / API 37, build `CP3A.260905.002`) from 2026-11-26 to 2026-12-06.** The Pixel Watch companion to [wear-sensor-map.md](wear-sensor-map.md), which answers the same question for a Galaxy Watch7: which raw sensors an ordinary app can read, and what Health Services offers beside them. What the app takes from the vendor is in [watch-vendors.md](../engineering/watch-vendors.md), "Google (Pixel Watch)".

Sources: `adb shell dumpsys sensorservice`; `adb shell dumpsys activity service com.google.android.wearable.healthservices`; a debug-only probe that asked Health Services for its capabilities and subscribed to every type it listed, and registered the vendor sensors at full rate, worn, for two to five minutes; and the debug watch app's measurement protocol (`scripts/wear-debug-report.py`) over a day and nights of wear. Health Services answered the same with a consumer Google account on the watch and with only a Workspace account, and with the vendor's health apps disabled.

## Readable by an ordinary app (no signature permission)

Every sensor comes as a waking and a non-waking variant with the same gate and buffer; the table lists the type once.

| Sensor | Type string | Permission | Buffer |
|---|---|---|---|
| Heart rate (processed bpm, on-change) | `android.sensor.heart_rate` | `android.permission.health.READ_HEART_RATE` | 3000 |
| Heart rate, extended | `com.google.sensor.heart_rate_extended` | `READ_HEART_RATE` | 3000 |
| Skin temperature | `com.google.sensor.skin_temperature` | `android.permission.health.READ_SKIN_TEMPERATURE` | 3000 |
| Step counter / detector | `android.sensor.step_counter`, `step_detector` | `ACTIVITY_RECOGNITION` | 3000 |
| Step cadence | `com.google.sensor.step_cadence` | `ACTIVITY_RECOGNITION` | 3000 |
| Barometer | `android.sensor.pressure` | none | 3000 |
| Off-body detector | `android.sensor.low_latency_offbody_detect` | none | 3000 |
| Accelerometer, gyroscope, magnetometer, gravity, linear acceleration, orientation | AOSP types | none | 3000 |
| Rotation vectors / light | AOSP types | none | 100 / 50 |

What the vendor types carry:

- **`heart_rate_extended` is the public heart rate again**: `values = [bpm, 0, status, 0…]`, the status following the accuracy (3, 2, 1; -1 off the wrist). At `SENSOR_DELAY_FASTEST`, worn for 324 s through rest, walking and arm movement, it gave exactly as many events as `heart_rate` (about 0.5 Hz) with the same bpm, and every other slot was zero. No beat intervals.
- **`skin_temperature`** gives the wrist's temperature in °C in `values[0]`, one channel (no ambient), on change in steps of 0.2 °C: about every 30 s while it moves (24.7 °C off the wrist, rising from 29.8 °C once worn), and silent for up to 50 minutes through a steady night.
- **`step_cadence`** gives steps per minute in `values[0]` while walking (90 to 103 here), several events a second, and -1 at rest.

## Gated by `com.google.pixelwatch.permission.READ_PRIVATE_SENSORS` (signature)

| Sensor | Type string | What it would give |
|---|---|---|
| PPG (TI) and PPG controller | `com.google.wear.sensor.ppg`, `com.google.sensor.ppg_controller` | raw light: beat intervals, HRV, breathing rate |
| ECG and lead detector (TI) | `com.google.sensor.ecg`, `ecg_lead_detector` | ECG |
| Galvanic skin response (TI) | `com.google.sensor.gsr` | skin conductance |
| 50 and 100 Hz accelerometer and gyroscope, IMU and magnetometer temperatures | vendor types | — |
| Gaze, raise to talk, one-handed gestures, glanceable state, misaligned charger | vendor types | — |

Absent: `android.sensor.heart_beat`, and any SpO2 sensor, open or gated. Google's ECG app reads the ECG through this same sensor (250 Hz, batched), not through a path of its own.

## Health Services

Health Services' own table (`dumpsys`) and its answer to an ordinary app (`CapabilitiesClient`) agree:

- **Passive**: heart rate, steps, distance, calories, floors and elevation gained, with daily totals; the user activity states (passive, exercise, asleep). Measure: heart rate only. Exercise: about 90 types, with heart rate, calories, distance, speed and pace, cadence, elevation, location, swim laps and, for running, the running dynamics.
- **Delivered** to an ordinary app: live and passive heart rate about every 2 s, and per-minute calories, steps, distance and floors. Raw and Health Services heart rate ran side by side for two minutes without either freezing. Its calories follow the watch's own Health Profile (weight, height), not an account.
- **No public type for SpO2, HRV, breathing rate, skin temperature, stress or VO2 max.** Asked for by name, with Android 17's permissions for them held, they are refused as "not supported by device passive monitoring capabilities". Wear OS 7's Health Services defines them (its emulator lists and delivers them), so this is the watch's choice.
- **The vendor's own types are numeric** (`65537`–`65549` passive, `131073`–`131078` in an exercise; Google's apps subscribe as `health_services.device_private.<n>`). An app is refused them: `Missing permissions: [com.google.android.wearable.healthservices.permission.OEM_OPAQUE_DATA_ACCESS]`, which is `signature|privileged`.

OpenWatch does not use Health Services (AGENTS.md: it is not a dependency).

## Behaviour over a day and a night

With the debug watch app, `hub-40s` (every recorder's batch fits its buffer), heart rate every 10 s from the raw sensor, the vendor's health app running alongside:

- **Batches arrive.** In doze the hub hands the heart rate's batches over about every 25 s, sooner than the 40 s asked for, about 145 wake-ups an hour at some 70 ms awake each. Over a worn day (12.6 h) no heart rate stretch longer than 2 minutes was missing, and the vendor's own heart rate kept writing too: no contention between the two readers.
- **A night under Pixel bedtime mode** with the synced sleep hold: every minute had a sleep row and a heart rate.
- **The accelerometer thins out when the arm is still.** It runs the 5 Hz request at 6.25 Hz (about 378 readings in a whole minute); in doze the median minute had about 200 and some minutes none, each a single isolated one. Minutes with few readings moved far less often than whole ones, so the hub seems to send the non-waking accelerometer less while the wrist is still, as the Galaxy hub does; not lost batches.
- **Drain** in doze: about 1.6 to 2.2 %/h by day, 1.7 to 1.9 %/h in bedtime mode, with the skin temperature sensor read all day in the later measurements.

## What follows for each wanted metric

| Metric | Route on a Pixel Watch | In OpenWatch |
|---|---|---|
| Heart rate, steps, ascent, sleep | Raw sensors, the same code as on Galaxy | built |
| Skin temperature | `com.google.sensor.skin_temperature` | built |
| HRV, breathing rate | Need beat intervals or raw PPG: both closed, and no Health Services type | not possible |
| SpO2 | No sensor and no Health Services type | not possible |
| The vendor's all-day calories and distance | Health Services only | not used: the phone estimates walking calories from the step cadence, and OpenVitals derives distance from the steps |
| ECG, skin conductance | Signature-gated | not possible |

Google's issue tracker has the requests for the closed parts: raw PPG, ECG and skin conductance through Health Services ([568850686](https://issuetracker.google.com/issues/568850686)), beat intervals ([484226247](https://issuetracker.google.com/issues/484226247), [487128730](https://issuetracker.google.com/issues/487128730)); the skin conductance sensor was open to apps on a Pixel Watch 3 until Wear OS 6 ([521893570](https://issuetracker.google.com/issues/521893570)). Others were closed as infeasible ([481590114](https://issuetracker.google.com/issues/481590114), [458071622](https://issuetracker.google.com/issues/458071622)).

## Open questions

1. Whether a Pixel Watch 2, 3 or 4 lists the same sensors behind the same gates (an issue on the tracker, [469370937](https://issuetracker.google.com/issues/469370937), reports a difference between the 2 and the 4).
2. How Health Services' all-day calories and distance compare with the phone's cadence-based walking calories and OpenVitals' distance from steps.

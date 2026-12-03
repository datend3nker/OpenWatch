# The Samsung accelerometer probe (spike, archived)

A debug-only probe of the Samsung Health Platform's continuous accelerometer,
written to answer one question: does the platform's stream keep the sensors
alive while a sleep hold runs without the lasting wake lock?

## What it is

`SamsungAccelProbe.kt`, under `wear/.../vendor/samsung/`. Debug builds only:
a long press on the status screen starts the probe. A night with the probe
running writes summaries, so the morning shows what the platform delivered
while the hold ran.

## What it found

- The platform names its continuous accelerometer `ACCELEROMETER`, like the
  plain sensor it stands in for (1758c83c).
- A night's probe writes summaries and holds without the lasting lock
  (20f78143) — the evidence behind the sleep minutes reading the Samsung
  platform's accelerometer in `review` (5cb75d37, d7c907a3).

## Open idea

Worth finding a way to set the sensors' frequency: a lower rate while the
watch is idle, tightened only when a hold holds. Related experiment
(`feat/accel-adaptive-rate`) found the watch's sensor rate floor is 6.25 Hz,
which made adaptive idle rate moot — any frequency control would have to work
within that floor, or through the platform's own configuration if it has one.

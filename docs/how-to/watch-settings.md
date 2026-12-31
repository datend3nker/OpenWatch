# Watch settings explained

> **Audience:** Everyone using the OpenWatch app on a Wear OS watch.
> **Related:** [Watches](../features/watches.md), [Install the watch app on a Wear OS watch](wear-os-sideload.md).

The OpenWatch watch app records on its own, with the screen off and the app closed. Its settings decide how often it measures, how it records your sleep and, on a Samsung watch, where some readings come from. Most people never need to change them: the defaults record everything, and the one thing worth doing is **turning on bedtime mode at night**.

The settings are on the watch under **Settings → Recording**, and on the phone on the watch's device screen under **Watch settings** (tap **Read from the watch** first). Both show the same settings, kept on the watch; a change on either side takes effect at once. On the watch, Recording lists its pages (All day, Sleep, Workouts, and Sources where the watch has a choice of source), each with how many of its switches are on; on the phone each area is a row that opens its settings. On the watch a setting that is on or off is a switch with its icon, and a tap on its name opens what it does; a source is a button that names the one in use, a tap steps to the next and a long press opens what it does.

Battery figures below come from a Galaxy Watch7 and are for the whole watch; see [Supported devices](../features/devices.md#expected-battery-use) for how they were measured.

## The short version

| If you want… | Do this |
|---|---|
| Complete sleep data | Turn on bedtime mode (or Do Not Disturb) when you go to bed |
| More battery by day | Heart rate: power save |
| A night to cost less battery | Sleep: synced wake-ups, with heart rate from the sensor (not yet measured how much it saves) |
| Skin temperature and blood oxygen at night (Samsung watches) | Switch them on, once, on the watch |
| Nothing recorded as a workout unless you start it | Detect workouts: off |

## All day

**Heart rate: every 10 s** (the default) or **power save**

- *Every 10 s:* a heart rate every 10 seconds, all day. You get a complete curve of the day, and the watch can notice when you fall asleep without bedtime mode. This costs the most battery by day: about 1.5% to 3.6% an hour with the screen off, depending on how much you move.
- *Power save:* a heart rate about every 10 minutes by day. Saves battery (not yet measured how much), but the day's curve is coarse, and if you fall asleep without bedtime mode the watch may not notice. While your sleep is being recorded and during a workout it still measures often.

## Sleep

The watch can only record your sleep completely while it stays awake: a sleeping watch hardly reads its motion sensor. So during sleep it holds itself awake and records every minute. It does this while **bedtime mode** is on (on watches without it, Do Not Disturb or theater mode between 21:00 and 09:00), or once it sees you falling asleep: ten still minutes, the arm keeping its angle, on the wrist with a falling heart rate (twenty by day). It stops when you wake up and move around, take the watch off, put it on the charger, or after ten hours. A look at the watch or the phone does not stop it.

Bedtime mode is the reliable way. The automatic start needs to see you fall asleep, so if you fall asleep right after putting the watch on, it may miss it.

**Sleep: wake lock** or **synced wake-ups**

How the watch stays awake while it records your sleep.

- *Wake lock:* keeps the watch awake all night. The most reliable choice; a night costs about 4% battery an hour, roughly 30% to 36% for eight hours.
- *Synced wake-ups:* lets the watch nap between heart rate readings and catch up on everything else at each one. Meant to use less battery; how much less is not yet measured. It works only with the heart rate from the watch's sensor, so with the Samsung platform's heart rate choose the wake lock. On a watch whose heart rate sensor cannot wake it, the watch uses the wake lock whichever you choose.

The default depends on the watch: synced wake-ups where the heart rate sensor can wake the watch, the wake lock where it cannot.

## Workouts

These two are on the watch only.

**Auto-pause** (on by default): a workout with GPS pauses by itself when you stand still for 8 seconds, and goes on when you move, with a buzz each time. A pause you tap stays until you tap again. After you tap Resume, it waits until you move before it can pause again.

**Detect workouts** (on by default): after 10 minutes of walking or running, or of a raised heart rate with few steps (a ride, once your phone has sent your maximum), the watch offers to record it as a workout, from where it began. Nothing is recorded unless you tap Record. It costs no extra battery. A sauna, a hot bath, rowing or a fever can look like a ride too, and every ride is offered as outdoor cycling without GPS.

## Sources

Shown only where the watch has something to offer here. On a Samsung watch that is all of the below: the watch can take some readings from the Samsung Health Platform that is built into it. These need the platform's Developer Mode on the watch; without it, the platform checks this app with Samsung. If a Samsung source fails, the watch falls back to its own sensor. A Pixel Watch with a skin temperature sensor shows skin temperature alone, read from that sensor.

**Heart rate: sensor** or **Samsung platform**

- *Sensor:* the watch's own heart rate, read right away.
- *Samsung platform:* the platform's heart rate. With the screen off it arrives up to 10 minutes late. Synced wake-ups do not work with it.

Workouts always use the sensor, whatever is chosen here.

**HRV: sensor**, **Samsung platform** or **Samsung PPG**

Heart rate variability, measured at night while you lie still.

- *Sensor:* worked out from the raw pulse signal.
- *Samsung platform:* from the platform's beat-to-beat data, which currently loses many beats, so fewer nights get a value.
- *Samsung PPG:* the platform's green light signal, read like the raw one. It needs access to additional health data.

**Skin temperature** (off by default): the skin temperature at your wrist while you sleep, once a minute. Uses little battery. The phone shows how it changes once three nights are recorded.

**Skin temperature all day** (Pixel Watch, off by default, shown with Skin temperature on): also measures it while you are awake and wearing the watch, for the dashboard's Skin temp now card. Those readings stay on the watch for a week; only the nights go to the phone and Health Connect. When the watch starts holding your sleep by itself at night, the quiet minutes it waited for go with the night too, so the night does not miss its first minutes. Uses little battery.

**SpO2** (off by default): blood oxygen every five minutes while you sleep and your arm is still, about 10 seconds of red light each, never during an HRV reading. Uses a little battery; skipped when your arm moves.

Skin temperature and SpO2 need a permission only the watch can grant: switch them on once on the watch. After that they can be switched from the phone too.

## Move reminder

After 50 minutes of sitting in your reminder hours (by default every day between 8:00 and 21:00), the watch reminds you to get up: it buzzes by itself and opens a full-screen card, "Time to move", waking the display if it is dark. In Do Not Disturb, which bedtime mode switches on too, there is only a silent notification, and with OpenWatch's notifications off there is nothing. The card closes when you walk, and its **Pause for today** button stops the reminders until the next day; the setting then says so, and switching it off and on ends the pause. The notification behind it is only the way in and goes on the first minute of walking. A few steps to the printer do not count as moving; a minute of walking does, and starts the count again. It does not come while the watch is off the wrist or charging, while it holds your sleep, or while a workout runs; without the physical activity permission it does not come at all, as the watch then cannot tell walking from sitting. While a call rings on the watch or a measurement runs, it waits. A wearer who stays seated is reminded again only after another 50 minutes. It reads the minutes the watch keeps anyway, so it costs no battery of its own. On by default, on the watch only (**Settings → Recording → All day → Move reminder**).

**Reminder hours**, the row under the switch, sets them: tap **From** or **Until** for an hour later, long-press for an hour earlier, and switch the weekdays. Hours do not run past midnight.

On the phone the same settings are in the watch's panel under **Move reminder**, below **Daily goals**: the switch, the two hours and the weekdays. The watch holds them, so it works without the phone, and whichever side changed last counts.

The reminder also looks at your cardio minutes (intensity minutes, vigorous ones counting double) from the watch's own heart rate and workouts. After 30 or more today it takes 100 minutes of sitting instead of 50. While the week, from Monday, is short of 150, the reminder says how many are missing. The watch counts the heart rate only when your age (from the body profile) or a maximum heart rate is set; without either, only workouts count.

package tech.mmarca.openwatch.wearlink

import java.util.UUID

/**
 * The line protocol between OpenWatch on the phone and the OpenWatch Wear OS
 * app, over an RFCOMM socket. Every line is UTF-8, space-separated fields,
 * `\n`-terminated. The phone sends a request line; the watch answers with zero
 * or more data lines and one terminating line, and waits for the next request.
 *
 * One source for both apps: `:wearlink` is compiled into `:app` and `:wear`.
 *
 * Every connection opens with one hello from the phone and one reply from the
 * watch; requests follow only after `OK`:
 * - `HELLO <version> <caps> <token> <name...>` — the highest version the phone speaks,
 *   its capabilities (`tm`, `bc`, `nb` or `-`), the secret it holds for this watch
 *   (`WearLinkToken`) and its Bluetooth name, the rest of the line. `nb` says the phone
 *   listens for the wrist's actions on its own service ([PHONE_SERVICE_UUID]); a watch
 *   keeps, per phone, whether its last hello said so.
 * - `OK <version> <caps> <name...>` — the watch knows that token for this phone.
 *   To a phone that announced `tm` it is `OK <version> <caps,tm> <epochMillis>
 *   <name...>`: the watch's clock as it answered, so the phone can see skew.
 *   Only such a phone gets the field, so no other ever reads it as the name.
 * - `PENDING` — the watch does not hold this token for this phone and is asking
 *   the wearer; the phone tries again later. That is a new phone, or a known
 *   one presenting another token (a reinstalled or reset app, or an impostor:
 *   the wearer tells them apart).
 * - `UNAUTHORIZED <mismatch|blocked>` — the phone is blocked. `mismatch` is
 *   what an older watch app answers to another token; the phone still reads it.
 * - `VERSION <min> <max>` — the phone's version is outside what the watch speaks.
 *   A phone that speaks one in that range too says hello once more with the
 *   highest both speak; a watch answers `OK` with the phone's version, the
 *   highest both speak. With none in common the range names who is behind.
 * - `ERROR <bad_hello|bad_request|busy|internal>` — the watch could not serve. (`gone` is the
 *   phone's alone, on the way back.)
 *
 * Requests:
 * - `PING` → `PONG`. Liveness only.
 * - `SINCE <key> <cursor> <limit>` → the series' lines by the watch's sequence
 *   numbers, then `END <count> <more> <cursor>` ([WearLinkSince]). For every
 *   series below with one line per value; only a series the watch announces by
 *   its key (`hr`, `sm`, `st`, `as`, `hv`, `rr`, `sk`, `o2`, `lg`) is served. Version 5
 *   replaced the eight per-series requests of version 4 (`HR_SINCE` and the rest).
 * - `GET_PREF` → one `PREF <key> <value>` line per setting the watch holds,
 *   then `END <count> 0`. Only a watch announcing `pref` serves it.
 * - `SET_PREF <key> <value>` → `PREF_OK`, or `ERROR bad_request` for a key or
 *   value the watch does not take ([WearLinkPreferences]).
 * - `GET_HW` → what the watch is built of and how the app listens to it, one
 *   `HW` line per item, then `END <count> <more>` ([WearLinkHardware]). Only a
 *   watch announcing `hw` serves it.
 * - `GET_SETS` → the settings the phone shows, as the watch describes them, then
 *   `END <count> <more>` ([WearLinkSettings]). Only a watch announcing `ds` serves it.
 * - `WO_SINCE <epochMillis> <limit>` → up to `limit` workouts, oldest first, each
 *   started after `epochMillis` (exclusive): its `WO` header, then its `WP`
 *   pauses and `WR` route points (see [WearLinkWorkout]), then one `END
 *   <count> <more>` that counts workouts. Only a watch announcing `wo` serves it.
 * - `PUT_DAY <epochDay> <sleep> <awake> <rem> <light> <deep> <restingBpm> <activeKcal>
 *   <distanceMetres>` → `DAY_OK`: the phone's figures for one day, which the
 *   watch shows ([WearLinkDaily]). Only a watch announcing `dy` serves it;
 *   added without a version bump.
 * - `PHONE_ACTIVE <epochMillis>` → `END 0 0`. The wearer unlocked the phone at
 *   that time: they are awake, so the watch ends a sleep hold it started by
 *   itself. Only a watch announcing `pa` serves it.
 * - `WO_CTL …` → one `WS` line: a workout recorded for an app on the phone
 *   ([WearLinkWorkoutControl]). Only a watch announcing `wc` serves it.
 * - `HR_LIVE <seconds>` → for up to `seconds` (at most [MAX_LIVE_SECONDS],
 *   less than the watch's idle timeout), one `HR` line as each reading
 *   arrives, then `END <count> 0`. Only a watch announcing `hl` serves it; a
 *   watch off the wrist answers `END 0 0` at once. Nothing is stored for it.
 * - `PLAN_PUT <slot> <goal> <name>` and `PLAN_KEEP <count>` → `PLAN_OK` each: the phone's
 *   workout plans, which the watch runs without the phone ([WearLinkPlans]). Only a watch
 *   announcing `pn` is sent them; added without a version bump.
 * - `NT_PUT <id> <seq> <last> <field> <chunk>`, `NT_DEL <id>` and
 *   `NT_KEEP <seq> <last> <ids>` → `END 0 0` each: the phone's notifications
 *   on the watch, a notification's text and its actions in base64url over as
 *   many lines as they take, posted on its last line; a removal; and the
 *   reconcile, which takes down every notification of this phone the list does
 *   not name ([WearLinkNotifications]). Only a watch announcing `nt` is sent
 *   them; added without a version bump. The watch holds them in memory and
 *   shows them as its own notifications, with their actions only for a phone
 *   that announced `nb`.
 *
 * Reply lines:
 * - `HR <epochMillis> <bpm>` — one heart rate sample.
 * - `ST <minuteMillis> <steps>` — the steps of one clock minute.
 * - `AS <minuteMillis> <decimetres>` — the height the barometer climbed in one clock minute.
 * - `HV <epochMillis> <rmssd10> <beats>` — one night-time window: its start,
 *   the RMSSD in tenths of a millisecond and the clean beats it rests on.
 * - `HD <epochMillis> <rmssd10> <beats>` — the same for a daytime window (a still wrist, a short
 *   window), in the same `hv` series as `HV`. A reader that does not know `HD` skips the line.
 * - `RR <epochMillis> <breaths10> <routes>` — the breathing rate of one
 *   night-time window, in tenths of a breath a minute, and how many routes
 *   (beat intervals, signal baseline) agreed on it.
 * - `O2 <epochMillis> <percent> <bpm|->` — one SpO2 spot measurement by the
 *   Samsung platform: its time, the saturation in percent, the heart rate.
 * - `SK <minuteMillis> <skin100> <ambient100>` — one minute of skin temperature
 *   (the Samsung platform or, on Pixel, the raw sensor) — its minute, skin and
 *   ambient in hundredths of °C.
 * - `LG <epochMillis> <type> <value1000> <second1000|-> <m|h>` — one entry made
 *   on the watch, logged by hand (`h`) or spot-measured (`m`), its values in
 *   thousandths of its type's unit ([WearLinkEntries]). Added without a
 *   version bump: a phone that does not know `lg` never asks for it.
 * - `RD <minuteMillis> <workoutStartMillis> <steps> <cadence10> ...` — one minute of a
 *   run's dynamics from the watch's motion sensors ([WearLinkDynamics]). Added without a
 *   version bump: a phone that does not know `rd` never asks for it.
 * - `SM <epochMillis> <kind> <offsetSeconds> <flags> <n> <mv10> <bpm|-> <hsd10|->
 *   <hn> <mx> <my> <mz> <sx> <sy> <sz> <zmin|-> <zmax|-> <zd10|->` — one sleep
 *   minute, the sleep pipeline's input on the phone, every field an integer
 *   and `-` meaning none. `docs/engineering/sleep-minute-features.md` defines
 *   each: `kind` is `R` (raw), `A` (awake) or `U` (unmeasurable); `flags` the
 *   bit field below; `n` the accelerometer samples; `mv10` the movement count
 *   times ten; `bpm`, `hsd10` and `hn` the minute's heart rate mean, standard
 *   deviation times ten and sample count; `mx..sz` the per-axis mean and
 *   standard deviation in milli-g; `zmin`, `zmax` the five-second z-angle
 *   extremes in degrees and `zd10` its mean change times ten.
 * - `END <count> <more>` — `count` data lines were sent; `more` is `1` when the
 *   limit cut the reply short and another request would return more. The `END`
 *   of a `SINCE` reply carries the cursor to ask with next as a fourth field.
 *
 * A line the receiver cannot parse is skipped, never fatal. A data line may grow
 * at its end: a reader takes the fields it knows and ignores any after them.
 *
 * The other way, from the watch to the phone, is a connection of its own: the
 * watch dials the phone's [PHONE_SERVICE_UUID] to carry what the wearer did on a
 * relayed notification, a dismissal, an action or a reply, says the same hello
 * with the token the phone gave it, and sends one request ([WearLinkWrist]).
 * Only a phone that announced `nb` is dialled.
 */
object WearLinkProtocol {

    /**
     * Bumped when a change is not backward compatible; the hello negotiates it. 5: the
     * per-series requests gave way to `SINCE`, so a peer of version 4 is told to update.
     */
    const val VERSION: Int = 5

    /** The oldest version this side still speaks. */
    const val MIN_VERSION: Int = 5

    /**
     * The RFCOMM service record the watch listens on and the phone connects to.
     * Distinct from the UUID OpenVitals used (4838d728-6e5a-4b95-a29d-a60032338301),
     * so an OpenVitals phone app never claims an OpenWatch watch, nor the reverse.
     */
    val SERVICE_UUID: UUID = UUID.fromString("cb9ccfd8-9e75-4773-ad00-08dd1df39c13")

    /**
     * The RFCOMM service record the phone listens on and the watch dials back to, with the
     * wearer's actions on a relayed notification ([WearLinkWrist]). Open only while the phone
     * relays notifications to a Wear OS watch; a phone that has it open announces [CAP_WRIST_ACTIONS].
     */
    val PHONE_SERVICE_UUID: UUID = UUID.fromString("7eb5777e-6127-45e4-8bac-971a7fa17f6c")

    const val HELLO: String = "HELLO"
    const val OK: String = "OK"
    const val PENDING: String = "PENDING"
    const val UNAUTHORIZED: String = "UNAUTHORIZED"
    const val VERSION_WORD: String = "VERSION"
    const val ERROR: String = "ERROR"
    const val PING: String = "PING"
    const val PONG: String = "PONG"
    const val HEART_RATE: String = "HR"
    const val SLEEP_MINUTE: String = "SM"
    const val STEP_MINUTE: String = "ST"
    const val ASCENT_MINUTE: String = "AS"
    const val HRV_WINDOW: String = "HV"

    /**
     * The tag of a daytime HRV window, in the same series (`hv`) as [HRV_WINDOW]. A tag of its own, not a
     * trailing field: an older phone reads the first four fields of an `HV` line and ignores the rest, so a
     * marker after them would be stored as a night window; an unknown tag it drops, and its cursor moves on.
     */
    const val HRV_DAY_WINDOW: String = "HD"
    const val RESPIRATORY_WINDOW: String = "RR"
    const val SPO2_MEASUREMENT: String = "O2"
    const val SKIN_MINUTE: String = "SK"
    const val HEART_RATE_LIVE: String = "HR_LIVE"
    const val PHONE_ACTIVE: String = "PHONE_ACTIVE"
    const val WORKOUTS_SINCE: String = "WO_SINCE"
    const val SET_PREFERENCE: String = "SET_PREF"
    const val PREFERENCE_OK: String = "PREF_OK"
    const val GET_PREFERENCES: String = "GET_PREF"
    const val PREFERENCE: String = "PREF"
    const val END: String = "END"

    /** Longer than this a line is a protocol violation; the reader closes rather than buffers. */
    const val MAX_LINE_LENGTH: Int = 512

    /** A device name longer than this is clipped on the wire. */
    const val MAX_NAME_LENGTH: Int = 48

    const val CAP_HEART_RATE: String = "hr"
    const val CAP_SLEEP_MINUTES: String = "sm"
    const val CAP_STEPS: String = "st"
    const val CAP_ASCENT: String = "as"
    const val CAP_LIVE_HEART_RATE: String = "hl"

    /** The watch measures heart rate variability at night: `SINCE hv`. */
    const val CAP_HRV: String = "hv"

    /** The watch measures the breathing rate in its night windows: `SINCE rr`. */
    const val CAP_RESPIRATORY_RATE: String = "rr"

    /** The watch records skin temperature, from the Samsung platform or Pixel's raw sensor: `SINCE sk`. */
    const val CAP_SKIN_TEMPERATURE: String = "sk"

    /** The watch measures SpO2 at night with the Samsung platform: `SINCE o2`. */
    const val CAP_SPO2: String = "o2"

    /** The watch takes `PHONE_ACTIVE`: the phone says when the wearer used it. */
    const val CAP_PHONE_ACTIVE: String = "pa"

    /** The watch records workouts and serves `WO_SINCE`. */
    const val CAP_WORKOUTS: String = "wo"

    /** The watch takes `GET_PREF` and `SET_PREF`: the phone can show and change its settings. */
    const val CAP_PREFERENCES: String = "pref"

    /** The phone reads the watch's clock in `OK`; a watch announces it back only with the time there. */
    const val CAP_CLOCK: String = "tm"

    /**
     * The phone knows the entry tokens `lean` and `bodywater` ([WearLinkEntries]). A phone that does not drops
     * those lines and moves its cursor past them, so a watch logs the two only for a phone that announced this.
     */
    const val CAP_BODY_COMPOSITION: String = "bc"

    /** The watch keeps the entries made on it, logged by hand or spot-measured: `SINCE lg` ([WearLinkEntries]). */
    const val CAP_ENTRIES: String = "lg"

    /** The watch keeps each run's dynamics from its motion sensors, a line a minute: `SINCE rd` ([WearLinkDynamics]). */
    const val CAP_RUN_DYNAMICS: String = "rd"

    /** The watch keeps the pulse-wave features of its short PPG windows, a line a window: `SINCE pw` ([WearLinkPulseWaves]). */
    const val CAP_PULSE_WAVE: String = "pw"
    /**
     * The watch keeps what its own alarm clock showed when it looked, a line a look: `SINCE al` ([WearLinkAlarmSamples]).
     * The phone merges them with its own samples for OpenLink's `sleep.alarm_set`.
     */
    const val CAP_ALARM_SAMPLES: String = "al"

    /** The watch keeps the ECGs recorded on it: `SINCE ec` for each recording, `SINCE et` for its trace ([WearLinkEcg]). */
    const val CAP_ECG: String = "ec"
    /** The ECGs' traces, in chunks a line each ([WearLinkEcg]); read with [CAP_ECG]. */
    const val CAP_ECG_TRACE: String = "et"

    /** The watch takes `PUT_DAY`: it shows the phone's figures for a day ([WearLinkDaily]). */
    const val CAP_DAY_SUMMARY: String = "dy"

    /** The watch takes `PLAN_PUT` and `PLAN_KEEP`: it keeps the phone's workout plans to run alone ([WearLinkPlans]). */
    const val CAP_PLANS: String = "pn"

    /** The watch takes `NT_PUT`, `NT_DEL` and `NT_KEEP`: it shows the phone's notifications ([WearLinkNotifications]). */
    const val CAP_NOTIFICATIONS: String = "nt"

    /** The watch takes `GET_HW`: it says what it is built of, for a report of a watch the app does not know ([WearLinkHardware]). */
    const val CAP_HARDWARE: String = "hw"

    /**
     * The phone, in its hello: it listens on [PHONE_SERVICE_UUID] for the wearer's actions on its
     * notifications ([WearLinkWrist]). A watch offers a notification's actions, and tells the
     * phone of a dismissal, only for a phone whose last hello announced it.
     */
    const val CAP_WRIST_ACTIONS: String = "nb"

    /**
     * The phone, in its hello: it reads a workout's `WL` segments ([WearLinkWorkout.Segment]): a pool swim's lengths, a machine's minutes.
     * A watch sends them only to a phone whose hello announced it; an older phone would stop at the
     * first line it does not know.
     */
    const val CAP_SEGMENTS: String = "sl"

    const val NO_CAPABILITIES: String = "-"

    /** The phone's opening line. */
    data class Hello(val version: Int, val capabilities: Set<String>, val token: String, val name: String)

    enum class UnauthorizedReason(val word: String) {
        MISMATCH("mismatch"),
        BLOCKED("blocked"),
        ;

        companion object {
            fun fromWord(word: String): UnauthorizedReason? = entries.firstOrNull { it.word == word }
        }
    }

    enum class ErrorCode(val word: String) {
        BAD_HELLO("bad_hello"),
        BAD_REQUEST("bad_request"),
        BUSY("busy"),
        INTERNAL("internal"),

        /** The phone's answer to a wrist request ([WearLinkWrist]) on a notification it no longer has. */
        GONE("gone"),
        ;

        companion object {
            fun fromWord(word: String): ErrorCode? = entries.firstOrNull { it.word == word }
        }
    }

    /** The watch's answer to a hello. */
    sealed class HelloReply {
        /** [clockMillis] is the watch's time as it answered, for a phone that announced [CAP_CLOCK]; [capabilities] never hold it. */
        data class Ok(val version: Int, val capabilities: Set<String>, val name: String, val clockMillis: Long? = null) : HelloReply()
        data object Pending : HelloReply()
        data class Unauthorized(val reason: UnauthorizedReason) : HelloReply()
        data class VersionMismatch(val min: Int, val max: Int) : HelloReply()
        data class Error(val code: ErrorCode) : HelloReply()
    }

    /** A request after the hello. */
    sealed class Request {
        data object Ping : Request()
        data class PhoneActive(val epochMillis: Long) : Request()
        data class WorkoutsSince(val sinceEpochMillis: Long, val limit: Int) : Request()
        data class SetPreference(val key: String, val value: String) : Request()
        data object GetPreferences : Request()
        data object GetHardware : Request()
        data object GetSettings : Request()
        data class LiveHeartRate(val seconds: Int) : Request()
        data class SeriesSince(val key: String, val cursor: String, val limit: Int) : Request()
        data class PutDay(val day: DaySummary) : Request()

        /** One `PLAN_PUT` or `PLAN_KEEP` ([WearLinkPlans]). */
        data class PlanLine(val line: WearLinkPlans.Line) : Request()

        /** One line of a notification ([WearLinkNotifications.PutLine]). */
        data class NotificationPut(val line: WearLinkNotifications.PutLine) : Request()

        /** The phone's notification [id] is gone. */
        data class NotificationDelete(val id: Int) : Request()

        /** One line of the reconcile ([WearLinkNotifications.KeepLine]). */
        data class NotificationKeep(val line: WearLinkNotifications.KeepLine) : Request()
        data class WorkoutControl(val control: WearLinkWorkoutControl.Control) : Request()
    }

    fun formatHello(hello: Hello): String =
        "$HELLO ${hello.version} ${formatCapabilities(hello.capabilities)} ${hello.token} ${cleanName(hello.name)}"

    /** Null unless [line] is a well-formed hello with a well-formed token. */
    fun parseHello(line: String): Hello? {
        val fields = fields(line)
        if (fields.size < 4 || fields[0] != HELLO) return null
        val version = fields[1].toIntOrNull() ?: return null
        val capabilities = parseCapabilities(fields[2]) ?: return null
        val token = fields[3]
        if (version < 1 || !WearLinkToken.isWellFormed(token)) return null
        return Hello(version, capabilities, token, cleanName(fields.drop(4).joinToString(" ")))
    }

    fun formatHelloReply(reply: HelloReply): String = when (reply) {
        is HelloReply.Ok -> reply.clockMillis?.let { clock ->
            "$OK ${reply.version} ${formatCapabilities(reply.capabilities + CAP_CLOCK)} $clock ${cleanName(reply.name)}"
        } ?: "$OK ${reply.version} ${formatCapabilities(reply.capabilities - CAP_CLOCK)} ${cleanName(reply.name)}"
        HelloReply.Pending -> PENDING
        is HelloReply.Unauthorized -> "$UNAUTHORIZED ${reply.reason.word}"
        is HelloReply.VersionMismatch -> "$VERSION_WORD ${reply.min} ${reply.max}"
        is HelloReply.Error -> "$ERROR ${reply.code.word}"
    }

    /** Null unless [line] is a well-formed hello reply. */
    fun parseHelloReply(line: String): HelloReply? {
        val fields = fields(line)
        if (fields.isEmpty()) return null
        return when (fields[0]) {
            OK -> {
                if (fields.size < 3) return null
                val version = fields[1].toIntOrNull() ?: return null
                val capabilities = parseCapabilities(fields[2]) ?: return null
                if (CAP_CLOCK !in capabilities) return HelloReply.Ok(version, capabilities, cleanName(fields.drop(3).joinToString(" ")))
                val clock = fields.getOrNull(3)?.toLongOrNull() ?: return null
                HelloReply.Ok(version, capabilities - CAP_CLOCK, cleanName(fields.drop(4).joinToString(" ")), clock)
            }
            PENDING -> if (fields.size == 1) HelloReply.Pending else null
            UNAUTHORIZED -> if (fields.size == 2) UnauthorizedReason.fromWord(fields[1])?.let(HelloReply::Unauthorized) else null
            VERSION_WORD -> {
                if (fields.size != 3) return null
                val min = fields[1].toIntOrNull() ?: return null
                val max = fields[2].toIntOrNull() ?: return null
                if (min < 1 || max < min) null else HelloReply.VersionMismatch(min, max)
            }
            ERROR -> if (fields.size == 2) ErrorCode.fromWord(fields[1])?.let(HelloReply::Error) else null
            else -> null
        }
    }

    fun formatError(code: ErrorCode): String = "$ERROR ${code.word}"

    fun formatRequest(request: Request): String = when (request) {
        Request.Ping -> PING
        is Request.PhoneActive -> "$PHONE_ACTIVE ${request.epochMillis}"
        is Request.WorkoutsSince -> "$WORKOUTS_SINCE ${request.sinceEpochMillis} ${request.limit.coerceIn(1, MAX_WORKOUTS_PER_REQUEST)}"
        is Request.SetPreference -> "$SET_PREFERENCE ${request.key} ${request.value}"
        Request.GetPreferences -> GET_PREFERENCES
        Request.GetHardware -> WearLinkHardware.GET
        Request.GetSettings -> WearLinkSettings.GET
        is Request.LiveHeartRate -> "$HEART_RATE_LIVE ${request.seconds.coerceIn(1, MAX_LIVE_SECONDS)}"
        is Request.SeriesSince -> WearLinkSince.formatRequest(request)
        is Request.PutDay -> WearLinkDaily.format(request.day)
        is Request.PlanLine -> when (val plan = request.line) {
            is WearLinkPlans.Line.Put -> WearLinkPlans.formatPut(plan.slot, plan.plan)
            is WearLinkPlans.Line.Keep -> WearLinkPlans.formatKeep(plan.count)
        }
        is Request.NotificationPut -> WearLinkNotifications.format(request.line)
        is Request.NotificationDelete -> WearLinkNotifications.formatDelete(request.id)
        is Request.NotificationKeep -> WearLinkNotifications.format(request.line)
        is Request.WorkoutControl -> WearLinkWorkoutControl.formatControl(request.control)
    }

    /** Null unless [line] is a well-formed request. */
    fun parseRequest(line: String): Request? {
        if (isPing(line)) return Request.Ping
        WearLinkSince.parseRequest(line)?.let { return it }
        parsePhoneActive(line)?.let { return it }
        parseSinceRequest(line, WORKOUTS_SINCE, MAX_WORKOUTS_PER_REQUEST)?.let { (since, limit) -> return Request.WorkoutsSince(since, limit) }
        if (fields(line) == listOf(GET_PREFERENCES)) return Request.GetPreferences
        if (fields(line) == listOf(WearLinkHardware.GET)) return Request.GetHardware
        if (fields(line) == listOf(WearLinkSettings.GET)) return Request.GetSettings
        parsePreferenceRequest(line)?.let { return it }
        parseLiveRequest(line)?.let { return Request.LiveHeartRate(it) }
        WearLinkDaily.parse(line)?.let { return Request.PutDay(it) }
        WearLinkPlans.parse(line)?.let { return Request.PlanLine(it) }
        WearLinkNotifications.parsePut(line)?.let { return Request.NotificationPut(it) }
        WearLinkNotifications.parseDelete(line)?.let { return Request.NotificationDelete(it) }
        WearLinkNotifications.parseKeep(line)?.let { return Request.NotificationKeep(it) }
        WearLinkWorkoutControl.parseControl(line)?.let { return Request.WorkoutControl(it) }
        return null
    }

    private fun parseLiveRequest(line: String): Int? {
        val fields = fields(line)
        if (fields.size != 2 || fields[0] != HEART_RATE_LIVE) return null
        val seconds = fields[1].toIntOrNull() ?: return null
        return if (seconds < 1) null else seconds.coerceAtMost(MAX_LIVE_SECONDS)
    }

    private fun formatCapabilities(capabilities: Set<String>): String =
        if (capabilities.isEmpty()) NO_CAPABILITIES else capabilities.sorted().joinToString(",")

    private fun parseCapabilities(field: String): Set<String>? {
        if (field == NO_CAPABILITIES) return emptySet()
        val words = field.split(',')
        if (words.any { word -> word.isEmpty() || word.any { !it.isLetterOrDigit() && it != '_' } }) return null
        return words.toSet()
    }

    /** Printable characters only, every run of whitespace or control characters one space, at most [MAX_NAME_LENGTH]. */
    fun cleanName(name: String): String =
        name.map { if (it.isWhitespace() || it.code < 0x20 || it.code == 0x7f) ' ' else it }
            .joinToString("")
            .split(' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .take(MAX_NAME_LENGTH)

    /** The longest one `HR_LIVE` runs: below the watch's 15-second idle timeout. The phone asks again. */
    const val MAX_LIVE_SECONDS: Int = 10

    /** The most workouts one `WO_SINCE` reply carries; each brings its own route, so the phone pages by workout. */
    const val MAX_WORKOUTS_PER_REQUEST: Int = 5

    /**
     * One night-time heart rate variability window, keyed on its start: the
     * RMSSD in tenths of a millisecond (integers on the wire) and the clean
     * beats it rests on.
     */
    data class HrvWindow(val epochMillis: Long, val rmssd10: Int, val beats: Int, val daytime: Boolean = false) {
        val rmssdMillis: Double get() = rmssd10 / 10.0
    }

    /** The breathing rate of one night-time window, keyed on its start; [routes] that agreed on it. */
    data class RespiratoryWindow(val epochMillis: Long, val breaths10: Int, val routes: Int) {
        val breathsPerMinute: Double get() = breaths10 / 10.0
    }

    /** One SpO2 spot measurement, keyed on its time; [bpm] is the heart rate the platform took with it. */
    data class Spo2Measurement(val epochMillis: Long, val percent: Int, val bpm: Int?)

    /** One minute of skin temperature, keyed on the minute's start, in hundredths of a degree Celsius. */
    data class SkinMinute(val epochMillis: Long, val skin100: Int, val ambient100: Int) {
        val skinCelsius: Double get() = skin100 / 100.0
    }

    data class HeartRateSample(val epochMillis: Long, val bpm: Int)

    /**
     * The steps the watch counted in one clock minute, keyed on the minute's
     * start. The watch rewrites a minute while late steps arrive. The count
     * only grows.
     */
    data class StepMinute(val epochMillis: Long, val steps: Int)

    /**
     * The height the watch's barometer climbed in one clock minute, in
     * decimetres, keyed on the minute's start. Elevators count too; the
     * phone keeps only minutes with steps and derives the floors from the
     * metres. The watch rewrites a minute while late readings arrive. The
     * count only grows.
     */
    data class AscentMinute(val epochMillis: Long, val decimetres: Int)

    /** What the watch said about one minute. The code is what goes on the wire. */
    enum class MinuteKind(val code: String) {
        RAW("R"),
        AWAKE("A"),
        UNMEASURABLE("U"),
        ;

        companion object {
            fun fromCode(code: String): MinuteKind? = entries.firstOrNull { it.code == code }
        }
    }

    /** Bits of the `flags` field. */
    const val FLAG_CHARGING: Int = 1
    const val FLAG_OFF_BODY: Int = 2
    const val FLAG_SCREEN_ON: Int = 4
    const val FLAG_HR_NO_CONTACT: Int = 8
    const val FLAG_HR_RECORDING: Int = 16
    const val FLAG_SPARSE: Int = 32

    /**
     * One minute of sleep input, as the wire carries it: integers, with the
     * tenths kept in the name. Null is `-`. [meanMilliG] and [sdMilliG] hold
     * x, y, z.
     */
    data class SleepMinute(
        val epochMillis: Long,
        val kind: MinuteKind,
        val offsetSeconds: Int,
        val flags: Int,
        val sampleCount: Int,
        val movement10: Int,
        val bpm: Int?,
        val heartRateSd10: Int?,
        val heartRateSamples: Int,
        val meanMilliG: IntArray,
        val sdMilliG: IntArray,
        val zAngleMin: Int?,
        val zAngleMax: Int?,
        val zAngleDelta10: Int?,
    ) {
        val movement: Float get() = movement10 / 10f
        val heartRateSd: Float? get() = heartRateSd10?.let { it / 10f }
        val zAngleDelta: Float? get() = zAngleDelta10?.let { it / 10f }

        fun hasFlag(flag: Int): Boolean = flags and flag != 0

        override fun equals(other: Any?): Boolean = other is SleepMinute && formatSleepMinute(this) == formatSleepMinute(other)

        override fun hashCode(): Int = formatSleepMinute(this).hashCode()
    }

    data class End(val count: Int, val more: Boolean)

    fun formatStepMinute(minute: StepMinute): String = "$STEP_MINUTE ${minute.epochMillis} ${minute.steps}"

    /** Null unless [line] is a well-formed `ST` line: a minute start and a plausible count. */
    fun parseStepMinute(line: String): StepMinute? {
        val fields = fields(line)
        if (fields.size < 3 || fields[0] != STEP_MINUTE) return null
        val at = fields[1].toLongOrNull() ?: return null
        val steps = fields[2].toIntOrNull() ?: return null
        if (at <= 0 || at % MINUTE_MILLIS != 0L || steps !in 1..MAX_STEPS_PER_MINUTE) return null
        return StepMinute(at, steps)
    }

    /** One setting the watch holds, as the reply to [GET_PREFERENCES] carries it. */
    fun formatPreference(key: String, value: String): String = "$PREFERENCE $key $value"

    /** Null unless [line] is a well-formed `PREF` line; the key and the value are the tokens `SET_PREF` takes. */
    fun parsePreference(line: String): Pair<String, String>? {
        val fields = fields(line)
        if (fields.size != 3 || fields[0] != PREFERENCE) return null
        if (!isPreferenceToken(fields[1]) || !isPreferenceToken(fields[2])) return null
        return fields[1] to fields[2]
    }

    private fun parsePreferenceRequest(line: String): Request.SetPreference? {
        val fields = fields(line)
        if (fields.size != 3 || fields[0] != SET_PREFERENCE) return null
        if (!isPreferenceToken(fields[1]) || !isPreferenceToken(fields[2])) return null
        return Request.SetPreference(fields[1], fields[2])
    }

    /** A preference key or value: the capability charset, so one line parses the same way. */
    private fun isPreferenceToken(token: String): Boolean =
        token.isNotEmpty() && token.all { it.isLetterOrDigit() || it == '_' }

    private fun parsePhoneActive(line: String): Request.PhoneActive? {
        val fields = fields(line)
        if (fields.size != 2 || fields[0] != PHONE_ACTIVE) return null
        val at = fields[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return Request.PhoneActive(at)
    }

    fun formatRespiratoryWindow(window: RespiratoryWindow): String =
        "$RESPIRATORY_WINDOW ${window.epochMillis} ${window.breaths10} ${window.routes}"

    /** Null unless [line] is a well-formed `RR` line: a time, a breathing rate of 6 to 30 a minute, one or two routes. */
    fun parseRespiratoryWindow(line: String): RespiratoryWindow? {
        val fields = fields(line)
        if (fields.size < 4 || fields[0] != RESPIRATORY_WINDOW) return null
        val at = fields[1].toLongOrNull() ?: return null
        val breaths10 = fields[2].toIntOrNull() ?: return null
        val routes = fields[3].toIntOrNull() ?: return null
        if (at <= 0 || breaths10 !in MIN_BREATHS10..MAX_BREATHS10 || routes !in 1..2) return null
        return RespiratoryWindow(at, breaths10, routes)
    }

    fun formatSpo2(measurement: Spo2Measurement): String =
        "$SPO2_MEASUREMENT ${measurement.epochMillis} ${measurement.percent} ${measurement.bpm ?: NO_VALUE}"

    /** Null unless [line] is a well-formed `O2` line: a time, 70 to 100 percent, and a plausible heart rate or none. */
    fun parseSpo2(line: String): Spo2Measurement? {
        val fields = fields(line)
        if (fields.size < 4 || fields[0] != SPO2_MEASUREMENT) return null
        val at = fields[1].toLongOrNull() ?: return null
        val percent = fields[2].toIntOrNull() ?: return null
        val bpm = if (fields[3] == NO_VALUE) null else fields[3].toIntOrNull() ?: return null
        if (at <= 0 || percent !in MIN_SPO2..MAX_SPO2 || (bpm != null && bpm !in MIN_BPM..MAX_BPM)) return null
        return Spo2Measurement(at, percent, bpm)
    }

    fun formatSkinMinute(minute: SkinMinute): String = "$SKIN_MINUTE ${minute.epochMillis} ${minute.skin100} ${minute.ambient100}"

    /** Null unless [line] is a well-formed `SK` line: a minute start and temperatures a wrist can have. */
    fun parseSkinMinute(line: String): SkinMinute? {
        val fields = fields(line)
        if (fields.size < 4 || fields[0] != SKIN_MINUTE) return null
        val at = fields[1].toLongOrNull() ?: return null
        val skin = fields[2].toIntOrNull() ?: return null
        val ambient = fields[3].toIntOrNull() ?: return null
        if (at <= 0 || at % MINUTE_MILLIS != 0L || skin !in MIN_SKIN100..MAX_SKIN100 || ambient !in MIN_AMBIENT100..MAX_AMBIENT100) return null
        return SkinMinute(at, skin, ambient)
    }

    fun formatHrvWindow(window: HrvWindow): String =
        "${if (window.daytime) HRV_DAY_WINDOW else HRV_WINDOW} ${window.epochMillis} ${window.rmssd10} ${window.beats}"

    /** Null unless [line] is a well-formed `HV` or `HD` line: a time, a plausible RMSSD and a plausible beat count. */
    fun parseHrvWindow(line: String): HrvWindow? {
        val fields = fields(line)
        if (fields.size < 4 || (fields[0] != HRV_WINDOW && fields[0] != HRV_DAY_WINDOW)) return null
        val at = fields[1].toLongOrNull() ?: return null
        val rmssd10 = fields[2].toIntOrNull() ?: return null
        val beats = fields[3].toIntOrNull() ?: return null
        if (at <= 0 || rmssd10 !in MIN_RMSSD10..MAX_RMSSD10 || beats !in 1..MAX_HRV_BEATS) return null
        return HrvWindow(at, rmssd10, beats, daytime = fields[0] == HRV_DAY_WINDOW)
    }

    fun formatAscentMinute(minute: AscentMinute): String = "$ASCENT_MINUTE ${minute.epochMillis} ${minute.decimetres}"

    /** Null unless [line] is a well-formed `AS` line: a minute start and a plausible ascent. */
    fun parseAscentMinute(line: String): AscentMinute? {
        val fields = fields(line)
        if (fields.size < 3 || fields[0] != ASCENT_MINUTE) return null
        val at = fields[1].toLongOrNull() ?: return null
        val decimetres = fields[2].toIntOrNull() ?: return null
        if (at <= 0 || at % MINUTE_MILLIS != 0L || decimetres !in 1..MAX_ASCENT_DECIMETRES_PER_MINUTE) return null
        return AscentMinute(at, decimetres)
    }

    fun formatSample(epochMillis: Long, bpm: Int): String = "$HEART_RATE $epochMillis $bpm"

    /** Null unless [line] is a well-formed `HR` line with a plausible rate. */
    fun parseSample(line: String): HeartRateSample? {
        val fields = fields(line)
        if (fields.size < 3 || fields[0] != HEART_RATE) return null
        val at = fields[1].toLongOrNull() ?: return null
        val bpm = fields[2].toIntOrNull() ?: return null
        if (at <= 0 || bpm !in MIN_BPM..MAX_BPM) return null
        return HeartRateSample(at, bpm)
    }

    fun formatSleepMinute(m: SleepMinute): String = buildString(96) {
        append(SLEEP_MINUTE).append(' ').append(m.epochMillis).append(' ').append(m.kind.code).append(' ')
        append(m.offsetSeconds).append(' ').append(m.flags).append(' ').append(m.sampleCount).append(' ')
        append(m.movement10).append(' ').append(m.bpm ?: NO_VALUE).append(' ').append(m.heartRateSd10 ?: NO_VALUE).append(' ')
        append(m.heartRateSamples)
        for (axis in 0 until 3) append(' ').append(m.meanMilliG[axis])
        for (axis in 0 until 3) append(' ').append(m.sdMilliG[axis])
        append(' ').append(m.zAngleMin ?: NO_VALUE).append(' ').append(m.zAngleMax ?: NO_VALUE)
        append(' ').append(m.zAngleDelta10 ?: NO_VALUE)
    }

    /** Null unless [line] is a well-formed `SM` line. A rate outside the plausible range reads as none. */
    fun parseSleepMinute(line: String): SleepMinute? {
        val f = fields(line)
        if (f.size < SLEEP_MINUTE_FIELDS || f[0] != SLEEP_MINUTE) return null
        val at = f[1].toLongOrNull() ?: return null
        val kind = MinuteKind.fromCode(f[2]) ?: return null
        val offset = f[3].toIntOrNull() ?: return null
        val flags = f[4].toIntOrNull() ?: return null
        val n = f[5].toIntOrNull() ?: return null
        val movement10 = f[6].toIntOrNull() ?: return null
        val bpm = optional(f[7]) ?: return null
        val heartRateSd10 = optional(f[8]) ?: return null
        val hn = f[9].toIntOrNull() ?: return null
        val mean = IntArray(3)
        val sd = IntArray(3)
        for (axis in 0 until 3) {
            mean[axis] = f[10 + axis].toIntOrNull() ?: return null
            sd[axis] = f[13 + axis].toIntOrNull() ?: return null
        }
        val zMin = optional(f[16]) ?: return null
        val zMax = optional(f[17]) ?: return null
        val zDelta10 = optional(f[18]) ?: return null
        if (at <= 0 || offset !in -MAX_OFFSET_SECONDS..MAX_OFFSET_SECONDS || flags < 0 || n < 0 || movement10 < 0 || hn < 0) return null
        return SleepMinute(
            epochMillis = at,
            kind = kind,
            offsetSeconds = offset,
            flags = flags,
            sampleCount = n,
            movement10 = movement10,
            bpm = bpm.value?.takeIf { it in MIN_BPM..MAX_BPM },
            heartRateSd10 = heartRateSd10.value,
            heartRateSamples = hn,
            meanMilliG = mean,
            sdMilliG = sd,
            zAngleMin = zMin.value,
            zAngleMax = zMax.value,
            zAngleDelta10 = zDelta10.value,
        )
    }

    /** An integer or `-`. Null for anything else, so the caller can reject the line. */
    private class Optional(val value: Int?)

    private fun optional(field: String): Optional? =
        if (field == NO_VALUE) Optional(null) else field.toIntOrNull()?.let { Optional(it) }

    private const val SLEEP_MINUTE_FIELDS = 19

    fun formatEnd(count: Int, more: Boolean): String = "$END $count ${if (more) 1 else 0}"

    /** Null unless [line] is a well-formed `END` line. */
    fun parseEnd(line: String): End? {
        val fields = fields(line)
        if (fields.size < 3 || fields[0] != END) return null
        val count = fields[1].toIntOrNull() ?: return null
        val more = when (fields[2]) {
            "0" -> false
            "1" -> true
            else -> return null
        }
        if (count < 0) return null
        return End(count, more)
    }

    /** True when [line] is the ping request. */
    fun isPing(line: String): Boolean = line.trim() == PING

    private fun parseSinceRequest(line: String, word: String, maxLimit: Int): Pair<Long, Int>? {
        val fields = fields(line)
        if (fields.size != 3 || fields[0] != word) return null
        val since = fields[1].toLongOrNull() ?: return null
        val limit = fields[2].toIntOrNull() ?: return null
        if (since < 0 || limit < 1) return null
        return since to limit.coerceAtMost(maxLimit)
    }

    private fun fields(line: String): List<String> = line.trim().split(' ').filter { it.isNotEmpty() }

    private const val NO_VALUE = "-"

    /** Eighteen hours: the widest UTC offset there is. */
    private const val MAX_OFFSET_SECONDS = 18 * 3600

    private const val MINUTE_MILLIS = 60_000L

    /** Sprinting is about 200 steps a minute. More means the counter jumped. */
    const val MAX_STEPS_PER_MINUTE: Int = 400

    /** A fast elevator climbs about 600 m a minute. More means the barometer jumped. */
    const val MAX_ASCENT_DECIMETRES_PER_MINUTE: Int = 9000

    /** An RMSSD of 0.1 to 300 ms, in tenths. Outside it the detector failed, not a heart. */
    const val MIN_RMSSD10: Int = 1
    const val MAX_RMSSD10: Int = 3000

    /** 6 to 30 breaths a minute, in tenths: the band the estimate reads. */
    const val MIN_BREATHS10: Int = 60
    const val MAX_BREATHS10: Int = 300

    /** Below 70 percent the reading is a failed measurement, not a sleeper. */
    const val MIN_SPO2: Int = 70
    const val MAX_SPO2: Int = 100

    /** A wrist reads 20 to 42 °C; the air around it -20 to 50 °C. In hundredths. */
    const val MIN_SKIN100: Int = 2000
    const val MAX_SKIN100: Int = 4200
    const val MIN_AMBIENT100: Int = -2000
    const val MAX_AMBIENT100: Int = 5000

    /** A window of a few minutes holds under a thousand beats. */
    const val MAX_HRV_BEATS: Int = 1000

    /** Outside this range the sensor is reporting noise, not a heart. */
    const val MIN_BPM: Int = 25
    const val MAX_BPM: Int = 250
}

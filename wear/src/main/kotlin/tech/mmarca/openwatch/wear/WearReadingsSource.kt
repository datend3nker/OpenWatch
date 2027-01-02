package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.temporal.ChronoUnit
import tech.mmarca.healthcalculations.insights.CardioLoadTimeWindow
import tech.mmarca.openwatch.wearlink.WorkoutMetrics
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.insights.WalkingEnergy
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wear.workout.MetricStoreWorkoutRows
import tech.mmarca.openwatch.wear.workout.WorkoutStore
import tech.mmarca.openwatch.wear.workout.workoutActiveKcal
import tech.mmarca.openwatch.wearlink.DaySummary
import tech.mmarca.openwatch.wearlink.WatchNightSummary
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkWorkout

/**
 * What the watch itself recorded, as the dashboard and the detail screens
 * read it: today by the hour and the last seven days by the day, each day
 * with the night that ended on it, and the entries made on the watch.
 *
 * A day that is over is read from the store once and kept. Only today is
 * read again, so a refresh costs one day of rows, not the week's. The
 * phone's figures for the days ([PhoneDays]) fill the tiles the watch
 * cannot, and the night that ended today gives the sleep's stages. A
 * heart-rate day is the largest, up to some 8 600 rows. The entries are few,
 * the month the store keeps of what a wearer logs by hand, and are read whole
 * each time, so the newest weight counts however old it is.
 */
internal class WearReadingsSource(
    private val store: MetricStore,
    private val clock: Clock = Clock.systemDefaultZone(),
    /** The water tile's goal, millilitres. */
    private val waterGoalMl: Double = DisplayPreferences.DEFAULT_WATER_GOAL_ML.toDouble(),
    /**
     * Whether skin temperature records all day (the source can, and the wearer switched it on); only
     * then is there a skin "now". Read at each load, off the main thread: it may read the settings file.
     */
    private val skinAllDay: () -> Boolean = { false },
    /** The body profile the workouts' energy rests on; read at each load, off the main thread. */
    private val bodyProfile: () -> BodyProfile = { BodyProfile() },
    /** The settings the cardio load rests on; read at each load, off the main thread. */
    private val preferences: () -> WatchPreferences? = { null },
    /** Four weeks of cardio load; one that keeps nothing by default. */
    private val loadHistory: CardioLoadHistory = CardioLoadHistory(null),
) {
    /** Each day's own cardio load with when it was worked out. */
    private val ownLoads = HashMap<LocalDate, Pair<Long, Int?>>()

    private val pastDays = HashMap<LocalDate, DayReadings>()

    /** Each day's own night, with the newest minute it was worked out from ([CLOSED] for a past day's). */
    private val ownNights = HashMap<LocalDate, Pair<Long, DaySummary?>>()
    private val workouts = WorkoutStore(MetricStoreWorkoutRows(store))

    /** A saved workout's energy is worked out once: the key changes with its header, its pauses or the body. */
    private var workoutKcal = emptyMap<Pair<WearLinkWorkout, BodyProfile>, Double?>()

    /** The tiles' values, and the stages of the night that ended today as the phone sent them. */
    data class Readings(
        val metrics: Map<MetricTile, MetricUiState> = emptyMap(),
        val sleepStages: Map<SleepStage, Double> = emptyMap(),
        val sleepNight: SleepNight? = null,
    )

    /**
     * The tiles' values now, read again every [REFRESH_MILLIS] while someone
     * collects. Today's time in the heart rate zones is counted on the basis
     * [zoneBasis] gives, here with the read, off the main thread; null counts
     * none. A basis that changes (the phone sent a maximum or a resting rate)
     * is read on at once, not at the next refresh, and so is an entry made on
     * the watch ([MetricStore.updates]) and a day the phone put
     * ([phoneDays]). New steps are read on soon too, at most every
     * [MIN_REFRESH_MILLIS]: while the app is on screen the step counter hands
     * each one over at once ([RecorderPlan.Plan.stepsLive]). [zoneBasis] and
     * [phoneDays] are collected on the IO dispatcher too, so they may load a
     * file when they start.
     */
    fun metrics(
        zoneBasis: Flow<HeartRateZones.Basis?>,
        phoneDays: Flow<Map<Long, DaySummary>> = flowOf(emptyMap()),
    ): Flow<Readings> = channelFlow {
        var reading: Job? = null
        val written = combine(store.updates(WearMetrics.ENTRIES), store.updates(WearMetrics.WORKOUTS)) { _, _ -> }
        combine(zoneBasis.distinctUntilChanged(), phoneDays, written) { basis, phone, _ -> basis to phone }
            .collect { (basis, phone) ->
                // One reader at a time: the days that are kept are not a shared map.
                reading?.cancelAndJoin()
                reading = launch {
                    // The count's present value is the read the refresh starts with; each write after it asks for one more.
                    merge(refreshes(), store.updates(WearMetrics.STEPS).drop(1)).conflate().collect {
                        val today = LocalDate.now(clock)
                        val figures = withOwnNights(phone, today)
                        send(Readings(load(basis, figures, today), WearReadings.sleepStages(figures, today), SleepNight.of(figures[today.toEpochDay()])))
                        delay(MIN_REFRESH_MILLIS)
                    }
                }
            }
    }.flowOn(Dispatchers.IO)

    /**
     * The phone's figures, with the nights and resting heart rates it has not
     * sent worked out from the watch's own minutes ([WatchNightSummary]). A
     * past night is estimated once. Today's is estimated only when read: on every
     * new minute while it may still be going on, rarely once it is over.
     */
    internal fun withOwnNights(phone: Map<Long, DaySummary>, today: LocalDate): Map<Long, DaySummary> {
        val zone = clock.zone
        val figures = phone.toMutableMap()
        ownNights.keys.retainAll { it > today.minusDays(DAYS.toLong()) }
        for (date in (DAYS - 1 downTo 0).map { today.minusDays(it.toLong()) }) {
            val day = date.toEpochDay()
            if (phone[day]?.sleepMinutes != null && phone[day]?.restingBpm != null) continue
            WatchNightSummary.fill(phone[day], ownNight(date, today, zone))?.let { figures[day] = it }
        }
        return figures
    }

    private fun ownNight(date: LocalDate, today: LocalDate, zone: ZoneId): DaySummary? {
        // A past day's window is closed: what was worked out once stands.
        ownNights[date]?.takeIf { date < today && it.first == CLOSED }?.let { return it.second }
        val from = date.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rows = store.since(WearMetrics.SLEEP_MINUTES, from - 1, ROW_LIMIT, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        val newest = if (date < today) CLOSED else rows.lastOrNull()?.epochMillis ?: 0L
        ownNights[date]?.takeIf { (from, night) -> newest == from || newest - from in 0 until nightWait(date, from, night, zone) }
            ?.let { return it.second }
        return WatchNightSummary.of(rows, date, zone).also { ownNights[date] = newest to it }
    }

    /**
     * How much newer the minutes must be before today's night, worked out from those up to [from], is
     * estimated again. A night that ended less than [NIGHT_OVER_MILLIS] before them may go on: any new
     * minute. One that is over, only in case the wearer fell asleep again.
     */
    private fun nightWait(date: LocalDate, from: Long, night: DaySummary?, zone: ZoneId): Long {
        val endMinute = night?.bedEndMinute ?: return NIGHT_OVER_MILLIS
        val end = date.atTime(LocalTime.ofSecondOfDay(endMinute * 60L)).atZone(zone).toInstant().toEpochMilli()
        return if (from - end < NIGHT_OVER_MILLIS) 1 else NIGHT_AGAIN_MILLIS
    }

    /** A read now and one every [REFRESH_MILLIS]. */
    private fun refreshes(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(REFRESH_MILLIS)
        }
    }

    internal fun load(zoneBasis: HeartRateZones.Basis? = null, phone: Map<Long, DaySummary> = emptyMap(), today: LocalDate = LocalDate.now(clock)): Map<MetricTile, MetricUiState> {
        val zone = clock.zone
        val days = (DAYS - 1 downTo 0).map { back ->
            val date = today.minusDays(back.toLong())
            // Only today's zones are shown, so a day that is kept is read without them.
            if (back == 0) read(date, zone, zoneBasis) else pastDays.getOrPut(date) { read(date, zone) }
        }
        pastDays.keys.retainAll { it >= today.minusDays(DAYS.toLong()) }
        val body = bodyProfile()
        val workouts = ownWorkouts(days.first().date, zone, body)
        val walking = days.flatMap { ownWalking(it.date, zone, body.weightKg, phone[it.date.toEpochDay()], workouts) }
        return WearReadings.metrics(days, clock.instant(), zone, readEntries(), waterGoalMl, phone, workouts, walking, cardioLoad(days, phone, zone))
    }

    /**
     * The kept four weeks of cardio load, raised by the watch's own score of the days it still
     * holds and by the phone's. A day that is over is scored once; today again after
     * [LOAD_AGAIN_MILLIS].
     */
    private fun cardioLoad(days: List<DayReadings>, phone: Map<Long, DaySummary>, zone: ZoneId): Map<Long, Int> {
        val now = clock.millis()
        val today = days.last().date
        val settings = preferences()
        val loads = HashMap<Long, Int>()
        for (day in days) {
            val date = day.date
            val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val own = ownLoads[date]?.takeIf { (at, _) -> at >= end || (date == today && now - at < LOAD_AGAIN_MILLIS) }
                ?: (now to settings?.let { ownLoad(day, phone[date.toEpochDay()]?.restingBpm, phone.values.maxByOrNull { day -> day.epochDay }?.restingBaselineBpm, it, zone) }).also { ownLoads[date] = it }
            val phoneLoad = phone[date.toEpochDay()]?.cardioLoad
            listOfNotNull(own.second, phoneLoad).maxOrNull()?.let { loads[date.toEpochDay()] = it }
        }
        ownLoads.keys.retainAll { it >= days.first().date }
        return loadHistory.merge(loads, today.toEpochDay())
    }

    private fun ownLoad(day: DayReadings, restingBpm: Int?, baselineBpm: Int?, settings: WatchPreferences, zone: ZoneId): Int? {
        val from = day.date.atStartOfDay(zone).toInstant()
        val until = day.date.plusDays(1).atStartOfDay(zone).toInstant()
        val beats = store.since(WearMetrics.HEART_RATE, from.toEpochMilli() - 1, TileDay.MAX_HEART_RATE_SAMPLES_PER_DAY, until.toEpochMilli())
            .map { WorkoutMetrics.Beat(it.epochMillis, it.bpm) }
        // A workout begun the day before may run into this one.
        val windows = workouts.headersWithPauses(from.minus(1, ChronoUnit.DAYS).toEpochMilli() - 1, MAX_WORKOUTS)
            .map { CardioLoadTimeWindow(maxOf(Instant.ofEpochMilli(it.startMillis), from), minOf(Instant.ofEpochMilli(it.endMillis), until)) }
            .filter { it.start < it.end }
        return DayCardioLoad.of(day.date, from, beats, day.stepsByHour.sum().toLong(), windows, restingBpm, baselineBpm, settings)
    }

    /**
     * The walking energy of [date]'s step minutes the phone's total may lack ([DayActiveEnergy]), by
     * [WalkingEnergy], the phone's estimate, outside the saved workouts. Read only where it can count.
     */
    private fun ownWalking(date: LocalDate, zone: ZoneId, weightKg: Double?, phone: DaySummary?, workouts: List<EnergySpan>): List<EnergySpan> {
        if (weightKg == null) return emptyList()
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        if (phone?.activeKcal != null) {
            val walkedUntil = phone.walkedUntil?.takeIf { it > 0 } ?: return emptyList()
            if (walkedUntil * MILLIS_PER_SECOND >= until - MINUTE_MILLIS) return emptyList()
        }
        return store.since(WearMetrics.STEPS, from - 1, ROW_LIMIT, until).mapNotNull { minute ->
            val end = minute.epochMillis + MINUTE_MILLIS
            val kcal = WalkingEnergy.activeKcalPerMinute(minute.steps, weightKg)
            if (kcal <= 0.0 || workouts.any { minute.epochMillis < it.endMillis && end > it.startMillis }) null else EnergySpan(minute.epochMillis, end, kcal)
        }
    }

    /** The watch's saved workouts that may touch the days from [first] on, with their active energy. */
    private fun ownWorkouts(first: LocalDate, zone: ZoneId, body: BodyProfile): List<EnergySpan> {
        // A workout lasts at most a day, so one begun the day before may run into the first.
        val saved = workouts.headersWithPauses(first.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1, MAX_WORKOUTS)
        workoutKcal = saved.associate { workout ->
            val key = workout to body
            key to if (key in workoutKcal) workoutKcal[key] else store.workoutActiveKcal(workout, body, zone)
        }
        return workoutKcal.mapNotNull { (key, kcal) -> kcal?.let { EnergySpan(key.first.startMillis, key.first.endMillis, it) } }
    }

    /** The entries made on the watch, oldest first, read again each time one is made. */
    fun entries(): Flow<List<WearLinkEntry>> =
        store.updates(WearMetrics.ENTRIES).map { readEntries() }.flowOn(Dispatchers.IO)

    /** Every entry the store keeps: the series' retention bounds them. */
    private fun readEntries(): List<WearLinkEntry> =
        store.since(WearMetrics.ENTRIES, -1L, ENTRY_LIMIT).filter { it.type != WearLinkEntry.Type.NAP_ANSWER && it.type != WearLinkEntry.Type.WOKE_ANSWER }

    private fun read(date: LocalDate, zone: ZoneId, zoneBasis: HeartRateZones.Basis? = null): DayReadings {
        // A row's time is its minute or sample start; a day is [midnight, next midnight).
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return WearReadings.day(
            date = date,
            zone = zone,
            heartRate = store.since(WearMetrics.HEART_RATE, from, ROW_LIMIT, until),
            steps = store.since(WearMetrics.STEPS, from, ROW_LIMIT, until),
            ascent = store.since(WearMetrics.ASCENT, from, ROW_LIMIT, until),
            night = night(WearReadings.nightWindow(date, zone)),
            zoneBasis = zoneBasis,
            // The held night's minutes and the watch-only day's: the skin "now" and its line are both.
            // A night-only source (Samsung's) has no "now": its held minutes stay the night's card.
            skin = if (!skinAllDay()) {
                emptyList()
            } else {
                (store.since(WearMetrics.SKIN_TEMPERATURE, from, ROW_LIMIT, until) +
                    store.since(WearMetrics.SKIN_TEMPERATURE_DAY, from, ROW_LIMIT, until)).sortedBy { it.epochMillis }
            },
        )
    }

    /** The night's vitals are read by night, noon to noon, not by the day: a night is not cut in two at midnight. */
    private fun night(window: NightWindow): NightRows {
        val from = window.startMillis - 1
        val until = window.endMillis
        return NightRows(
            hrv = store.since(WearMetrics.HRV, from, ROW_LIMIT, until),
            spo2 = store.since(WearMetrics.SPO2, from, ROW_LIMIT, until),
            skin = store.since(WearMetrics.SKIN_TEMPERATURE, from, ROW_LIMIT, until),
            respiratory = store.since(WearMetrics.RESPIRATORY_RATE, from, ROW_LIMIT, until),
        )
    }

    private companion object {
        const val LOAD_AGAIN_MILLIS = 5 * 60_000L

        const val DAYS = 7
        const val REFRESH_MILLIS = 30_000L

        /** The shortest time between two reads, however fast the steps come: a read is today's rows, thousands of them. */
        const val MIN_REFRESH_MILLIS = 2_000L

        /**
         * Above a day's most of any series: the heart rate's, a sample every ten seconds, and one
         * a second while a workout runs ([TileDay.MAX_HEART_RATE_SAMPLES_PER_DAY]).
         */
        const val ROW_LIMIT = TileDay.MAX_HEART_RATE_SAMPLES_PER_DAY

        /** Above a month of entries at any pace a wearer logs by hand. */
        const val ENTRY_LIMIT = 10_000

        /** Above a week of workouts at any pace a wearer records them. */
        const val MAX_WORKOUTS = 200
        const val NIGHT_AGAIN_MILLIS = 2 * 60 * 60_000L
        const val NIGHT_OVER_MILLIS = 30 * 60_000L
        const val CLOSED = -1L
        const val MINUTE_MILLIS = 60_000L
        const val MILLIS_PER_SECOND = 1000L
    }
}

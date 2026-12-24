package tech.mmarca.openwatch.link

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkObservation
import tech.mmarca.openlink.OpenLinkObservationKey
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.devices.alarm.AlarmClockSample
import tech.mmarca.openwatch.devices.alarm.AlarmClockSampler
import tech.mmarca.openwatch.devices.alarm.WatchAlarmSampleStore
import tech.mmarca.openwatch.devices.alarm.mergeAlarmSamples
import tech.mmarca.openwatch.devices.core.SkiMinute
import tech.mmarca.openwatch.devices.core.SkiMinuteStore
import tech.mmarca.openwatch.devices.core.SleepRating
import tech.mmarca.openwatch.devices.core.SleepRatingStore
import tech.mmarca.openwatch.devices.core.woke.WokeEntry
import tech.mmarca.openwatch.devices.core.woke.WokeQuestionStore

/**
 * What OpenWatch publishes over OpenLink's `observations` capability (version 8): the morning
 * sleep rating the wearer gave on the watch, whether an alarm was set when the phone looked, whether the wearer woke
 * up by themselves (`sleep.woke_naturally`, 1 or 0, at the time it was answered, after the wake-up), and
 * the per-minute ascent and steps of the minutes inside a ski workout (`ascent.minute` in metres,
 * `steps.minute`, each lasting a minute from its start; [SkiMinuteStore] holds only those minutes).
 * Only these keys are offered; a later key is a new entry of [KEYS]. All of them sit behind the one
 * `observations` switch of the Connected apps screen, which OpenLink's host checks per app.
 *
 * The binder thread reads [held], a bounded list in memory; the persistent sources (the
 * sleep rating store, the alarm clock sampler) are collected into it at start and on every
 * change, so no call does I/O.
 */
@Singleton
class LinkObservations(
    ratings: Flow<List<SleepRating>>,
    alarms: Flow<List<AlarmClockSample>>,
    skiMinutes: Flow<List<SkiMinute>>,
    scope: CoroutineScope,
    woke: Flow<List<WokeEntry>> = flowOf(emptyList()),
) {

    @Inject
    constructor(
        ratings: SleepRatingStore,
        alarmClock: AlarmClockSampler,
        watchAlarms: WatchAlarmSampleStore,
        skiMinutes: SkiMinuteStore,
        @ApplicationScope scope: CoroutineScope,
        woke: WokeQuestionStore,
    ) : this(ratings.ratings, combine(alarmClock.samplesFlow, watchAlarms.samplesFlow, ::mergeAlarmSamples), skiMinutes.minutes, scope, woke.entries)

    private val state = MutableStateFlow<List<OpenLinkObservation>>(emptyList())

    /** The observations held, oldest first. */
    val held: StateFlow<List<OpenLinkObservation>> get() = state

    init {
        scope.launch { combine(ratings, alarms, skiMinutes, woke, ::linkObservations).collect { state.value = it } }
    }

    fun keys(): List<OpenLinkObservationKey> = KEYS

    /** The observations after [sinceMillis] of [key] (every key when null); the library sorts and pages. */
    fun observations(key: String?, sinceMillis: Long): List<OpenLinkObservation> =
        state.value.filter { (key == null || it.key == key) && it.atMillis > sinceMillis }

    companion object {
        const val KEY_SLEEP_RATING = "sleep.rating"
        const val KEY_SLEEP_ALARM_SET = "sleep.alarm_set"
        const val KEY_SLEEP_WOKE_NATURALLY = "sleep.woke_naturally"
        const val KEY_ASCENT_MINUTE = "ascent.minute"
        const val KEY_STEPS_MINUTE = "steps.minute"
        internal const val MINUTE_MILLIS = 60_000L

        /** The most observations held, over every key; the oldest go first. Room for the ratings, the alarm looks and two per ski minute. */
        const val MAX_HELD: Int = 5_000

        val KEYS: List<OpenLinkObservationKey> = listOf(
            OpenLinkObservationKey(KEY_SLEEP_RATING, "rating 1-5"),
            OpenLinkObservationKey(KEY_SLEEP_ALARM_SET, "flag"),
            OpenLinkObservationKey(KEY_SLEEP_WOKE_NATURALLY, "flag"),
            OpenLinkObservationKey(KEY_ASCENT_MINUTE, "m"),
            OpenLinkObservationKey(KEY_STEPS_MINUTE, "steps"),
        )
    }
}

/** The observations of the four sources, oldest first, at most [LinkObservations.MAX_HELD]. */
internal fun linkObservations(ratings: List<SleepRating>, alarms: List<AlarmClockSample>, ski: List<SkiMinute>, woke: List<WokeEntry> = emptyList()): List<OpenLinkObservation> =
    (
        ratings.map {
            OpenLinkObservation(LinkObservations.KEY_SLEEP_RATING, it.atMillis, it.stars.toDouble(), 0L, it.deviceId)
        } + alarms.map {
            OpenLinkObservation(LinkObservations.KEY_SLEEP_ALARM_SET, it.sampledAtMillis, if (it.alarmSet) 1.0 else 0.0, 0L, null)
        } + woke.mapNotNull { entry ->
            entry.answer?.let { OpenLinkObservation(LinkObservations.KEY_SLEEP_WOKE_NATURALLY, it.atMillis, if (it.natural) 1.0 else 0.0, 0L, null) }
        } + ski.flatMap {
            listOfNotNull(
                it.metres?.let { m -> OpenLinkObservation(LinkObservations.KEY_ASCENT_MINUTE, it.startMillis, m, LinkObservations.MINUTE_MILLIS, null) },
                it.steps?.let { n -> OpenLinkObservation(LinkObservations.KEY_STEPS_MINUTE, it.startMillis, n.toDouble(), LinkObservations.MINUTE_MILLIS, null) },
            )
        }
        ).sortedBy { it.atMillis }.takeLast(LinkObservations.MAX_HELD)

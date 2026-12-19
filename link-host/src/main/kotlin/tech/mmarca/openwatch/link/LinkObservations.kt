package tech.mmarca.openwatch.link

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkObservation
import tech.mmarca.openlink.OpenLinkObservationKey
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.devices.alarm.AlarmClockSample
import tech.mmarca.openwatch.devices.alarm.AlarmClockSampler
import tech.mmarca.openwatch.devices.alarm.WatchAlarmSampleStore
import tech.mmarca.openwatch.devices.alarm.mergeAlarmSamples
import tech.mmarca.openwatch.devices.core.SleepRating
import tech.mmarca.openwatch.devices.core.SleepRatingStore

/**
 * What OpenWatch publishes over OpenLink's `observations` capability (version 7): the morning
 * sleep rating the wearer gave on the watch and whether an alarm was set when the phone looked.
 * Only these two keys are offered; a later key is a new entry of [KEYS].
 *
 * The binder thread reads [held], a bounded list in memory; the persistent sources (the
 * sleep rating store, the alarm clock sampler) are collected into it at start and on every
 * change, so no call does I/O.
 */
@Singleton
class LinkObservations(
    ratings: Flow<List<SleepRating>>,
    alarms: Flow<List<AlarmClockSample>>,
    scope: CoroutineScope,
) {

    @Inject
    constructor(
        ratings: SleepRatingStore,
        alarmClock: AlarmClockSampler,
        watchAlarms: WatchAlarmSampleStore,
        @ApplicationScope scope: CoroutineScope,
    ) : this(ratings.ratings, combine(alarmClock.samplesFlow, watchAlarms.samplesFlow, ::mergeAlarmSamples), scope)

    private val state = MutableStateFlow<List<OpenLinkObservation>>(emptyList())

    /** The observations held, oldest first. */
    val held: StateFlow<List<OpenLinkObservation>> get() = state

    init {
        scope.launch { combine(ratings, alarms, ::linkObservations).collect { state.value = it } }
    }

    fun keys(): List<OpenLinkObservationKey> = KEYS

    /** The observations after [sinceMillis] of [key] (every key when null); the library sorts and pages. */
    fun observations(key: String?, sinceMillis: Long): List<OpenLinkObservation> =
        state.value.filter { (key == null || it.key == key) && it.atMillis > sinceMillis }

    companion object {
        const val KEY_SLEEP_RATING = "sleep.rating"
        const val KEY_SLEEP_ALARM_SET = "sleep.alarm_set"

        /** The most observations held, over both keys; the oldest go first. */
        const val MAX_HELD: Int = 1_000

        val KEYS: List<OpenLinkObservationKey> = listOf(
            OpenLinkObservationKey(KEY_SLEEP_RATING, "rating 1-5"),
            OpenLinkObservationKey(KEY_SLEEP_ALARM_SET, "flag"),
        )
    }
}

/** The observations of the two sources, oldest first, at most [LinkObservations.MAX_HELD]. */
internal fun linkObservations(ratings: List<SleepRating>, alarms: List<AlarmClockSample>): List<OpenLinkObservation> =
    (
        ratings.map {
            OpenLinkObservation(LinkObservations.KEY_SLEEP_RATING, it.atMillis, it.stars.toDouble(), 0L, it.deviceId)
        } + alarms.map {
            OpenLinkObservation(LinkObservations.KEY_SLEEP_ALARM_SET, it.sampledAtMillis, if (it.alarmSet) 1.0 else 0.0, 0L, null)
        }
        ).sortedBy { it.atMillis }.takeLast(LinkObservations.MAX_HELD)

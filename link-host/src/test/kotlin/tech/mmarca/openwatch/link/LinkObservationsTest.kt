package tech.mmarca.openwatch.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openlink.OpenLinkObservation
import tech.mmarca.openlink.OpenLinkObservationKey
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.alarm.AlarmClockSample
import tech.mmarca.openwatch.devices.alarm.AlarmClockSampler
import tech.mmarca.openwatch.devices.alarm.WatchAlarmSampleStore
import tech.mmarca.openwatch.devices.core.SleepRating
import tech.mmarca.openwatch.devices.core.SleepRatingStore

class LinkObservationsTest {

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val ratings = MutableStateFlow<List<SleepRating>>(emptyList())
    private val alarms = MutableStateFlow<List<AlarmClockSample>>(emptyList())
    private val observations = LinkObservations(ratings, alarms, scope)

    @After fun stop() = scope.cancel()

    @Test fun `exactly the two keys are offered, with their units`() {
        assertEquals(
            listOf(OpenLinkObservationKey("sleep.rating", "rating 1-5"), OpenLinkObservationKey("sleep.alarm_set", "flag")),
            observations.keys(),
        )
    }

    @Test fun `ratings and alarm samples become observations of their keys`() {
        ratings.value = listOf(SleepRating(3_000L, 4, "watch"))
        alarms.value = listOf(AlarmClockSample(1_000L, 9_000L), AlarmClockSample(2_000L, null))
        assertEquals(
            listOf(
                OpenLinkObservation("sleep.alarm_set", 1_000L, 1.0, 0L, null),
                OpenLinkObservation("sleep.alarm_set", 2_000L, 0.0, 0L, null),
                OpenLinkObservation("sleep.rating", 3_000L, 4.0, 0L, "watch"),
            ),
            observations.observations(null, 0L),
        )
        assertEquals(listOf(4.0), observations.observations("sleep.rating", 0L).map { it.value })
        assertEquals(listOf(2_000L), observations.observations("sleep.alarm_set", 1_000L).map { it.atMillis })
        assertEquals(emptyList<OpenLinkObservation>(), observations.observations("sleep.rating", 3_000L))
    }

    @Test fun `the watch's alarm samples are merged into the one alarm observation, each at its own time`() {
        val phonePrefs = FakeSharedPreferences()
        var clock = 10_000L
        val sampler = AlarmClockSampler(phonePrefs, { null }, { clock })
        val watch = WatchAlarmSampleStore(FakeSharedPreferences())
        val fed = LinkObservations(SleepRatingStore(FakeSharedPreferences()), sampler, watch, scope)
        sampler.sample()
        assertEquals(listOf(10_000L to 0.0), fed.held.value.map { it.atMillis to it.value })
        watch.add(listOf(AlarmClockSample(5_000L, 90_000L)))
        clock = 20_000L
        sampler.sample()
        assertEquals(
            listOf(5_000L to 1.0, 10_000L to 1.0, 20_000L to 1.0),
            fed.held.value.filter { it.key == "sleep.alarm_set" }.map { it.atMillis to it.value },
        )
    }

    @Test fun `a new rating shows at once and the oldest are dropped past the bound`() {
        alarms.value = (1..LinkObservations.MAX_HELD + 5).map { AlarmClockSample(it.toLong(), null) }
        assertEquals(LinkObservations.MAX_HELD, observations.held.value.size)
        assertEquals(6L, observations.held.value.first().atMillis)
        ratings.value = listOf(SleepRating(5_000_000L, 5, null))
        assertEquals("sleep.rating", observations.held.value.last().key)
    }

    @Test fun `the library pages the answer, keeping every observation at the last one's time`() {
        alarms.value = (1..OpenLinkObservation.MAX_PER_ANSWER + 10).map { AlarmClockSample(it.toLong(), 1L) }
        val first = OpenLinkObservation.page(observations.observations("sleep.alarm_set", 0L), "sleep.alarm_set", 0L)
        assertEquals(OpenLinkObservation.MAX_PER_ANSWER, first.size)
        val next = OpenLinkObservation.page(observations.observations("sleep.alarm_set", first.last().atMillis), "sleep.alarm_set", first.last().atMillis)
        assertEquals(10, next.size)
    }

    @Test fun `the stores feed it from their persistent state at start and on each change`() {
        val prefs = FakeSharedPreferences()
        var clock = 10L
        val sampler = AlarmClockSampler(prefs, { 99L }, { clock })
        val store = SleepRatingStore(FakeSharedPreferences())
        store.add(SleepRating(5L, 3, "w"))
        sampler.sample()
        val fed = LinkObservations(store, sampler, WatchAlarmSampleStore(FakeSharedPreferences()), scope)
        assertEquals(listOf("sleep.rating", "sleep.alarm_set"), fed.held.value.map { it.key })
        clock = 20L
        sampler.sample()
        store.add(SleepRating(30L, 5, "w"))
        assertEquals(listOf(5L, 10L, 20L, 30L), fed.held.value.map { it.atMillis })
    }
}

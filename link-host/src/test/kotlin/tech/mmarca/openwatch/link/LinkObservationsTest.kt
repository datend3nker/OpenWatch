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
import tech.mmarca.openwatch.devices.core.SkiMinute
import tech.mmarca.openwatch.devices.core.woke.WokeQuestionStore
import tech.mmarca.openwatch.devices.core.SleepRating
import tech.mmarca.openwatch.devices.core.SleepRatingStore

class LinkObservationsTest {

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val ratings = MutableStateFlow<List<SleepRating>>(emptyList())
    private val alarms = MutableStateFlow<List<AlarmClockSample>>(emptyList())
    private val ski = MutableStateFlow<List<SkiMinute>>(emptyList())
    private val woke = MutableStateFlow<List<tech.mmarca.openwatch.devices.core.woke.WokeEntry>>(emptyList())
    private val observations = LinkObservations(ratings, alarms, ski, scope, woke)

    @After fun stop() = scope.cancel()

    @Test fun `exactly these keys are offered, with their units`() {
        assertEquals(
            listOf(OpenLinkObservationKey("sleep.rating", "rating 1-5"), OpenLinkObservationKey("sleep.alarm_set", "flag"),
                OpenLinkObservationKey("sleep.woke_naturally", "flag"),
                OpenLinkObservationKey("ascent.minute", "m"),
                OpenLinkObservationKey("steps.minute", "steps"),
            ),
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
        val fed = LinkObservations(SleepRatingStore(FakeSharedPreferences()), sampler, watch, tech.mmarca.openwatch.devices.core.SkiMinuteStore(FakeSharedPreferences()), scope, woke = WokeQuestionStore(null))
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
        val fed = LinkObservations(store, sampler, WatchAlarmSampleStore(FakeSharedPreferences()), tech.mmarca.openwatch.devices.core.SkiMinuteStore(FakeSharedPreferences()), scope, woke = WokeQuestionStore(null))
        assertEquals(listOf("sleep.rating", "sleep.alarm_set"), fed.held.value.map { it.key })
        clock = 20L
        sampler.sample()
        store.add(SleepRating(30L, 5, "w"))
        assertEquals(listOf(5L, 10L, 20L, 30L), fed.held.value.map { it.atMillis })
    }

    @Test fun `a ski minute becomes an ascent and a steps observation of a minute each, a missing field none`() {
        ski.value = listOf(SkiMinute(60_000L, 4.5, 0), SkiMinute(120_000L, 0.0, null), SkiMinute(180_000L, null, 20))
        assertEquals(
            listOf(
                OpenLinkObservation("ascent.minute", 60_000L, 4.5, 60_000L, null),
                OpenLinkObservation("steps.minute", 60_000L, 0.0, 60_000L, null),
                OpenLinkObservation("ascent.minute", 120_000L, 0.0, 60_000L, null),
                OpenLinkObservation("steps.minute", 180_000L, 20.0, 60_000L, null),
            ),
            observations.observations(null, 0L),
        )
        assertEquals(listOf(60_000L, 120_000L), observations.observations("ascent.minute", 0L).map { it.atMillis })
        // since is exclusive, as for every key.
        assertEquals(listOf(180_000L), observations.observations("steps.minute", 60_000L).map { it.atMillis })
        assertEquals(emptyList<OpenLinkObservation>(), observations.observations("ascent.minute", 120_000L))
    }

    @Test fun `the ski minutes crowd out neither the ratings nor the alarm looks`() {
        ratings.value = listOf(SleepRating(1L, 3, null))
        alarms.value = listOf(AlarmClockSample(2L, null))
        ski.value = (1..SkiMinuteStoreBound).map { SkiMinute(1_000L + it * 60_000L, 1.0, 1) }
        assertEquals(1, observations.observations("sleep.rating", 0L).size)
        assertEquals(1, observations.observations("sleep.alarm_set", 0L).size)
        assertEquals(SkiMinuteStoreBound * 2, observations.held.value.count { it.key.endsWith(".minute") })
    }

    @Test fun `every observation held is of an offered key, which is all the host lets out behind the observations switch`() {
        ratings.value = listOf(SleepRating(1L, 3, null))
        alarms.value = listOf(AlarmClockSample(2L, 5L))
        ski.value = listOf(SkiMinute(60_000L, 1.0, 2))
        val offered = observations.keys().map { it.key }.toSet()
        assertEquals(true, observations.held.value.all { it.key in offered })
    }

    private companion object {
        val SkiMinuteStoreBound = tech.mmarca.openwatch.devices.core.SkiMinuteStore.MAX_MINUTES
    }

    @Test fun `the wearer's answers become sleep woke_naturally observations at the time they were given, none for an open night`() {
        woke.value = listOf(
            tech.mmarca.openwatch.devices.core.woke.WokeEntry(20_800L, 1_000L, tech.mmarca.openwatch.devices.core.woke.WokeAnswer(natural = true, automatic = false, atMillis = 5_000L)),
            tech.mmarca.openwatch.devices.core.woke.WokeEntry(20_801L, 2_000L, tech.mmarca.openwatch.devices.core.woke.WokeAnswer(natural = false, automatic = true, atMillis = 9_000L)),
            tech.mmarca.openwatch.devices.core.woke.WokeEntry(20_802L, 3_000L, null),
        )
        assertEquals(
            listOf(5_000L to 1.0, 9_000L to 0.0),
            observations.observations("sleep.woke_naturally", 0L).map { it.atMillis to it.value },
        )
        assertEquals(listOf(9_000L), observations.observations("sleep.woke_naturally", 5_000L).map { it.atMillis })
        assertEquals(true, observations.keys().any { it.key == "sleep.woke_naturally" })
    }
}

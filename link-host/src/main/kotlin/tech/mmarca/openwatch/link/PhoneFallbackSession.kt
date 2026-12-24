package tech.mmarca.openwatch.link

import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkPhoneSegment
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase

/** Where the phone's own positions come from while the watch is out of reach ([AndroidPhoneLocationSource]). */
internal interface PhoneLocationSource {
    enum class Start { STARTED, NO_PERMISSION, REFUSED }

    /** A source of its own for one more user: stopping it leaves the others listening. */
    fun own(): PhoneLocationSource = this

    /** Starts listening; [onFix] is called on any thread. Nothing is heard without the grant, and nothing is started then. */
    fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit): Start

    /** Stops what [start] began. Safe when it began nothing. */
    fun stop()

    object None : PhoneLocationSource {
        override fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit) = Start.REFUSED
        override fun stop() = Unit
    }
}

/**
 * One workout's phone fallback: the [PhoneFallbackRule] decides, the [source] hears positions, the [PhoneTrack] adds
 * them up, and [publish] hands the figures to the app that started the workout, as the live figures it already reads
 * (version 9): the phone's distance, speed, altitude and time on top of what the watch last said, with no heart rate,
 * since the phone has none. Memory only; the foreground service behind [source] lives as long as this takes over.
 */
internal class PhoneFallbackSession(
    private val source: PhoneLocationSource,
    private val clock: () -> Long,
    private val publish: (OpenLinkLiveMetrics) -> Unit,
    private val rule: PhoneFallbackRule = PhoneFallbackRule(),
    private val publishEveryMillis: Long = PUBLISH_MILLIS,
    private val onFailed: () -> Unit = {},
) {
    enum class Tick { NONE, ENGAGED, FAILED, RELEASED }

    private val track = PhoneTrack()
    private var lastWatch: OpenLinkLiveMetrics? = null
    private var lastPublished = 0L
    private val recorded = mutableListOf<OpenLinkPhoneSegment>()
    private var engagedAt = 0L
    private var engagedWith = track.figures(0)

    /** The stretches the phone recorded and finished, oldest first: what the workout's summary marks. */
    val segments: List<OpenLinkPhoneSegment>
        @Synchronized get() = recorded.toList()

    /** Whether the phone listens: set by a takeover that started, cleared by [release]. */
    private var active = false

    /** Whether the phone has recorded anything the watch's account lacks. */
    @get:Synchronized
    val hasTrack: Boolean get() = !track.figures(clock()).isEmpty

    /** The watch's own last figures, for what the phone's add up to. */
    @Synchronized
    fun watchSaid(metrics: OpenLinkLiveMetrics) {
        lastWatch = metrics
    }

    fun tick(reachable: Boolean, phase: RecordedWorkoutPhase?): Tick {
        val now = clock()
        return when (synchronized(this) { rule.observe(now, reachable, phase) }) {
            PhoneFallbackRule.Step.NONE -> Tick.NONE
            PhoneFallbackRule.Step.ENGAGE -> engage(now)
            PhoneFallbackRule.Step.RELEASE -> {
                release()
                // The watch kept its own account of the gap (or has none the phone could add to): its figures hold.
                synchronized(this) { track.clear() }
                Tick.RELEASED
            }
        }
    }

    private fun engage(now: Long): Tick {
        val from = synchronized(this) {
            val silent = rule.silentSince ?: now
            // A retry after a service that failed mid-stretch starts now, not over the stretch already kept.
            if (recorded.lastOrNull()?.let { it.endMillis > silent } == true) now else silent
        }
        synchronized(this) {
            track.begin(from)
            // The track starts when the watch went quiet, not when the grace ran out.
            engagedAt = from
            engagedWith = track.figures(now)
        }
        val started = source.start(::onFix, ::startFailed) == PhoneLocationSource.Start.STARTED
        if (started) {
            synchronized(this) { active = true }
            return Tick.ENGAGED
        }
        synchronized(this) {
            track.end(now)
            rule.engageFailed()
        }
        return Tick.FAILED
    }

    /** The service could not go on after it was started (no foreground, no GPS): the attempt is closed and tried again at the next silent answer. */
    private fun startFailed() {
        val wasActive = synchronized(this) {
            track.end(clock())
            rule.engageFailed()
            active.also { if (it) keepSegment(); active = false }
        }
        if (wasActive) {
            source.stop()
            onFailed()
        }
    }

    /** The user switched the fallback off: the phone stops listening and the session starts over, ready for a later switch on. */
    fun disable() {
        release()
        synchronized(this) {
            track.clear()
            rule.reset()
        }
    }

    private fun onFix(fix: PhoneFix) {
        val now = clock()
        val figures = synchronized(this) {
            if (!track.add(fix) || now - lastPublished < publishEveryMillis) return
            lastPublished = now
            merged(now)
        }
        publish(figures)
    }

    /** The watch is back, or the workout is over: the phone stops listening, and the track stays as it is. */
    fun release() {
        val wasActive = synchronized(this) {
            track.end(clock())
            active.also { if (it) keepSegment(); active = false }
        }
        if (wasActive) source.stop()
    }

    /** The stretch just ended, if the phone heard any position in it. */
    private fun keepSegment() {
        val now = clock()
        val figures = track.figures(now)
        if (figures.fixCount <= engagedWith.fixCount || now <= engagedAt) return
        recorded += OpenLinkPhoneSegment(
            startMillis = engagedAt,
            endMillis = now,
            distanceMeters = (figures.distanceMeters - engagedWith.distanceMeters).coerceAtLeast(0),
            ascentMeters = (figures.ascentMeters - engagedWith.ascentMeters).coerceAtLeast(0),
        )
    }

    /** The figures of the whole workout so far, the watch's and the phone's together. */
    @Synchronized
    fun mergedNow(): OpenLinkLiveMetrics? = if (track.figures(clock()).isEmpty) null else merged(clock())

    private fun merged(now: Long): OpenLinkLiveMetrics =
        PhoneGapMerge.merge(lastWatch, track.figures(now), now)

    companion object {
        const val PUBLISH_MILLIS = 3_000L
    }
}

/** What the phone's track and the watch's last figures make together. */
internal object PhoneGapMerge {
    /**
     * The watch's time and distance up to where it went silent, plus the phone's from there. No heart rate and zone,
     * since the phone has none and the watch's would be stale; no plan step, which only the watch follows. Never a
     * figure the phone did not measure: a missing speed or altitude is null.
     */
    fun merge(watch: OpenLinkLiveMetrics?, phone: PhoneTrackFigures, nowMillis: Long): OpenLinkLiveMetrics = OpenLinkLiveMetrics(
        elapsedSeconds = (watch?.elapsedSeconds ?: 0) + phone.elapsedSeconds,
        distanceMeters = (watch?.distanceMeters ?: 0) + phone.distanceMeters,
        speedDmPerSecond = phone.speedMetersPerSecond?.let { Math.round(it * 10).toInt() },
        altitudeMeters = phone.altitudeMeters,
        lapCount = watch?.lapCount,
        atMillis = nowMillis,
    ).valid()
}

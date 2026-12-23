package tech.mmarca.openwatch.devices.garmin

import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.core.performance.runSuspendCatching

/**
 * The forwarder's view of the radio lease. A seam over [RadioLeaseRegistry] so the
 * hold-and-yield dance can be tested with a fake. Owner tags are strings
 * because they end up in logcat.
 */
interface GarminRadioLease {
    /** Takes the lease on [address], or false when something else holds it. */
    fun acquire(address: String, owner: String): Boolean

    /** Announces that [owner] wants a held lease. Makes the holder's next [renew] fail. */
    fun request(address: String, owner: String)

    /** Extends a held lease. False once expired, taken, or requested by someone else. */
    fun renew(address: String, owner: String): Boolean

    /** Releases a lease. A no-op when [owner] is not the holder. */
    fun release(address: String, owner: String)

    /** Who holds [address], or null when it is free. Diagnostic. */
    fun owner(address: String): String?

    /** Who is asking for [address] while another holds it, or null. Diagnostic. */
    fun waiter(address: String): String? = null

    companion object {
        /** Lease lifetime without renewal. Short, so a killed holder cannot wedge the radio. */
        val ttl: Duration = 15.seconds
        val renewInterval: Duration = 5.seconds

        /**
         * Lifetime of a fresh lease. The holder opens its link next and renews only once that
         * is up, and a connect may take the GATT client's 20 s timeout. With [ttl] the lease
         * lapsed during a slow connect and another owner opened a second link.
         */
        val acquireTtl: Duration = 30.seconds
    }
}

/** Owner tags, mirroring the Flutter build's `GarminRadioOwner`. */
object GarminRadioOwners {
    const val SYNC = "sync"
    const val FIND = "find"
    const val SETTINGS = "settings"
    const val NOTIFICATIONS = "notifications"
}

/** The real lease: the process's [RadioLeaseRegistry], with this interface's TTL. */
class RegistryGarminRadioLease(private val leases: RadioLeaseRegistry) : GarminRadioLease {
    override fun acquire(address: String, owner: String): Boolean =
        leases.acquire(address, owner, GarminRadioLease.acquireTtl.inWholeMilliseconds)

    override fun request(address: String, owner: String) =
        leases.request(address, owner)

    override fun renew(address: String, owner: String): Boolean =
        leases.renew(address, owner, GarminRadioLease.ttl.inWholeMilliseconds)

    override fun release(address: String, owner: String) =
        leases.release(address, owner)

    override fun owner(address: String): String? = leases.owner(address)

    override fun waiter(address: String): String? = leases.waiter(address)
}

/**
 * Holds one link to the watch open while it is in range and announces notifications
 * over it. A Garmin watch expects a continuously connected phone.
 *
 * [coalesceWindow] lets a burst share one connect, bounded by [maxCoalesceWait].
 * [reconnectBackoff] doubles up to [maxReconnectBackoff]; a notification that arrives
 * meanwhile dials at once, though not sooner than [reconnectBackoff] after a failure.
 * A failed lease renewal means someone asked for the radio: the link drops and returns after
 * [yieldRetryDelay]. A link that fails a send is broken: what it could not carry waits for the
 * next one, dialled after [brokenLinkRedial]. [scope] must dispatch sequentially.
 */
class GarminNotificationForwarder(
    private val scope: CoroutineScope,
    private val address: String,
    private val phoneName: String,
    private val manufacturer: String,
    private val model: String,
    /** Guards the radio against everything else in this process. */
    private val lease: GarminRadioLease,
    /** Injected so tests drive the state machine without Bluetooth. */
    private val openLink: suspend (GarminNotificationLinkRequest) -> GarminNotificationLink,
    private val onFindPhone: ((durationSeconds: Int) -> Unit)? = null,
    private val onFindPhoneCancel: (() -> Unit)? = null,
    private val weatherProvider: (() -> tech.mmarca.openwatch.devices.weather.WeatherSnapshot?)? = null,
    private val agpsSource: GarminAgpsSource? = null,
    /** The watch's hydration log, handed to every link. */
    private val hydration: GarminHydrationLog? = null,
    private val calendarProvider: ((beginEpochSeconds: Long, endEpochSeconds: Long) -> List<GarminCalendarEvent>?)? = null,
    /** Where a held link hands recordings the watch announces. */
    private val heldSyncOwner: GarminHeldSyncOwner? = null,
    private val locationProvider: (() -> GarminPhoneLocation?)? = null,
    private val hostForeground: (() -> Boolean)? = null,
    /** Live-streaming services to open on each link, and where readings go. */
    private val realtimeServices: () -> Set<GarminRealtimeService> = { emptySet() },
    private val onRealtimeReading: ((GarminRealtimeReading) -> Unit)? = null,
    private val setupWizardPending: (() -> Boolean)? = null,
    private val onSetupWizardCompleted: (() -> Unit)? = null,
    private val music: GarminMusicPort? = null,
    private val coalesceWindow: Duration = 1500.milliseconds,
    private val maxCoalesceWait: Duration = 4.seconds,
    /** First delay after the watch goes out of range. Doubles up to [maxReconnectBackoff]. */
    private val reconnectBackoff: Duration = 15.seconds,
    private val maxReconnectBackoff: Duration = 5.minutes,
    /** How long to stay off the radio after yielding it. */
    private val yieldRetryDelay: Duration = 20.seconds,
    /** How long a held link may finish a file transfer before it yields the radio anyway. */
    private val maxSyncHold: Duration = 2.minutes,
    /** How long to wait before retrying when the radio is held by something else. */
    private val busyRetry: Duration = 10.seconds,
    /** How soon a link that failed a send is dialled again. Once; a second break waits the backoff. */
    private val brokenLinkRedial: Duration = 2.seconds,
    /** The clock the reconnect waits are measured on. A test passes its scheduler's. */
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val renewInterval: Duration = GarminRadioLease.renewInterval,
    /** Called when the forwarder has given up: no link, nothing queued, no reconnect pending. */
    private val onIdle: (() -> Unit)? = null,
    /** Invoked when the wearer acts on a notification. Handed to every link. */
    private val onAction: (suspend (GarminNotificationActionRequest) -> Unit)? = null,
    /** An app's display name by package, handed to every link. */
    private val appLabel: ((String) -> String?)? = null,
    /** Where the link's comings and goings are noted beside what it pulls. */
    private val trace: GarminSyncTrace? = null,
) {

    private fun note(line: String) {
        trace?.add(GarminSyncTrace.HELD, line)
    }

    /** Announcements waiting for a link. Bounded by the native buffer upstream. */
    private val queue = mutableListOf<Pending>()

    private var link: GarminNotificationLink? = null
    private var goneJob: Job? = null

    private var coalesceJob: Job? = null
    private var coalesceDeadlineJob: Job? = null
    private var retryJob: Job? = null
    private var renewJob: Job? = null

    private var connecting = false
    private var disposed = false

    /** Grows while the watch cannot be reached, or its links keep breaking. Reset when a link opens. */
    private var backoff: Duration = Duration.ZERO

    /** When [retryJob] fires, while it is a reconnect a notification may bring forward. */
    private var hastenableRetryDue: TimeMark? = null

    /** When the last dial gave up, or the last link broke under a send. */
    private var lastFailure: TimeMark? = null

    /** A link broke under a send and nothing has got through since. The next break waits the backoff. */
    private var brokeBeforeSending = false

    /** Whether a link is currently open. Diagnostic and test-facing. */
    val isLinkOpen: Boolean get() = link?.isOpen == true

    /** Opens and holds the link now, with nothing queued. Companion mode's entry. */
    fun ensureLink() {
        scope.launch { reopen() }
    }

    /** Relays a foreground change when a link is up. The next link sends it at handshake. */
    fun setHostForeground(foreground: Boolean) {
        scope.launch {
            val current = link ?: return@launch
            if (!current.isOpen) return@launch
            current.setHostForeground(foreground)
        }
    }

    /** Relays the player state when a link is up. The next link sends it when the watch asks. */
    fun pushMusic(state: GarminMusicState) {
        scope.launch {
            val current = link ?: return@launch
            if (!current.isOpen) return@launch
            current.pushMusic(state)
        }
    }

    /** Opens or closes a live-streaming service on the current link. */
    fun setRealtimeService(service: GarminRealtimeService, enabled: Boolean) {
        scope.launch {
            val current = link ?: return@launch
            if (!current.isOpen) return@launch
            current.setRealtimeService(service, enabled)
        }
    }

    /** Queues [notification] for the watch. Callable from any thread. */
    fun post(notification: GarminNotification) {
        scope.launch { enqueue(Pending.Post(notification)) }
    }

    /** Queues a withdrawal for a notification the phone has dismissed. */
    fun withdraw(notificationId: Long) {
        scope.launch { enqueue(Pending.Withdraw(notificationId)) }
    }

    private suspend fun enqueue(item: Pending) {
        if (disposed) return
        queue.add(item)

        val current = link
        if (current != null && current.isOpen) {
            // The link is already up: nothing to coalesce.
            drain()
            return
        }
        if (connecting) return
        if (retryJob != null) {
            if (item is Pending.Post) hastenReconnect()
            return
        }

        coalesceJob?.cancel()
        coalesceJob = scope.launch {
            delay(coalesceWindow)
            openAndDrain()
        }
        // First arrival starts the ceiling; later ones must not push it out.
        if (coalesceDeadlineJob == null) {
            coalesceDeadlineJob = scope.launch {
                delay(maxCoalesceWait)
                coalesceJob?.cancel()
                openAndDrain()
            }
        }
    }

    private suspend fun openAndDrain() {
        cancelUnlessSelf(coalesceJob)
        coalesceJob = null
        cancelUnlessSelf(coalesceDeadlineJob)
        coalesceDeadlineJob = null
        if (disposed || connecting || queue.isEmpty()) return
        if (link?.isOpen == true) {
            drain()
            return
        }

        connecting = true
        try {
            if (!lease.acquire(address, GarminRadioOwners.NOTIFICATIONS)) {
                // A user-initiated sync or find owns the radio. Notifications wait;
                // GNCS is pull-based, so the watch asks again later.
                val holder = lease.owner(address)
                GarminLog.log(
                    "[GARMIN-NOTIFY] radio held by ${holder ?: "another task"}; " +
                        "retrying in ${busyRetry.inWholeSeconds}s",
                )
                scheduleRetry()
                return
            }

            GarminLog.log(
                "[GARMIN-NOTIFY] opening a link for ${queue.size} notification(s)",
            )
            val opened = openLink(
                GarminNotificationLinkRequest(
                    address = address,
                    phoneName = phoneName,
                    manufacturer = manufacturer,
                    model = model,
                    onAction = onAction,
                    appLabel = appLabel,
                    onFindPhone = onFindPhone,
                    onFindPhoneCancel = onFindPhoneCancel,
                    weatherProvider = weatherProvider,
                    agpsSource = agpsSource,
                    hydration = hydration,
                    calendarProvider = calendarProvider,
                    heldSyncOwner = heldSyncOwner,
                    locationProvider = locationProvider,
                    hostForeground = hostForeground,
                    realtimeServices = realtimeServices(),
                    onRealtimeReading = onRealtimeReading,
                    setupWizardPending = setupWizardPending,
                    onSetupWizardCompleted = onSetupWizardCompleted,
                    music = music,
                    trace = trace,
                ),
            )
            if (disposed) {
                // Teardown that must finish: cancellation is swallowed here on purpose.
                runCatching { opened.close() }
                lease.release(address, GarminRadioOwners.NOTIFICATIONS)
                return
            }
            link = opened
            // A link that opens only to break under its first send has not proved the watch back.
            if (!brokeBeforeSending) backoff = Duration.ZERO
            goneJob = scope.launch {
                opened.onGone.first()
                // A newer link may have replaced this one before its teardown ran.
                if (link !== opened) return@launch
                // Say what was observed, not what it was assumed to mean.
                GarminLog.log(
                    "[GARMIN-NOTIFY] the transport reported a disconnect; will reconnect",
                )
                note("link dropped")
                closeLink(reconnect = true)
            }
            startRenewals()
            GarminLog.log("[GARMIN-NOTIFY] link held open")
            note("link up")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            GarminLog.log("[GARMIN-NOTIFY] could not open a link: $error")
            note("link not opened")
            lastFailure = timeSource.markNow()
            lease.release(address, GarminRadioOwners.NOTIFICATIONS)
            // The queue is kept: the watch is momentarily away, not gone.
            connecting = false
            scheduleReconnect()
            return
        } finally {
            connecting = false
        }

        drain()
    }

    /**
     * Renews the lease and gives the radio up the moment somebody else asks.
     * A failed renewal means stop, whatever the cause.
     */
    private fun startRenewals() {
        renewJob?.cancel()
        renewJob = scope.launch {
            // Renewals refused in a row. Bounds how long a transfer may hold the radio.
            var refusedTicks = 0
            while (true) {
                delay(renewInterval)
                if (disposed || link == null) continue
                if (lease.renew(address, GarminRadioOwners.NOTIFICATIONS)) {
                    refusedTicks = 0
                    continue
                }
                refusedTicks += 1
                val current = link
                if (current?.isSynchronizing == true &&
                    renewInterval * refusedTicks <= maxSyncHold &&
                    lease.acquire(address, GarminRadioOwners.NOTIFICATIONS)
                ) {
                    GarminLog.log(
                        "[GARMIN-NOTIFY] radio requested; finishing active sync before yielding",
                    )
                    note("radio asked for; finishing the pull first")
                    continue
                }
                GarminLog.log(
                    "[GARMIN-NOTIFY] the radio was requested by something the user " +
                        "started; yielding",
                )
                // Who asked, as its fixed tag: a sync, the settings link or a find. One that
                // took the lease after this link's lapsed holds it and no longer waits.
                val asker = lease.waiter(address)
                    ?: lease.owner(address)?.takeIf { it != GarminRadioOwners.NOTIFICATIONS }
                note("link given up for ${asker ?: "another task"}")
                closeLink(reconnect = true, after = yieldRetryDelay)
                break
            }
        }
    }

    private fun scheduleRetry() {
        retryJob?.cancel()
        hastenableRetryDue = null
        retryJob = scope.launch {
            delay(busyRetry)
            retryJob = null
            openAndDrain()
        }
    }

    /**
     * Re-establishes the link after [after], or after a growing backoff. Only a backoff is
     * [hastenable]: a yield or a quick redial is not the watch being away.
     */
    private fun scheduleReconnect(after: Duration? = null, hastenable: Boolean = after == null) {
        if (disposed) return
        retryJob?.cancel()
        val delayFor = after ?: nextBackoff()
        GarminLog.log("[GARMIN-NOTIFY] reconnecting in ${delayFor.inWholeSeconds}s")
        note("redial in ${delayFor.inWholeSeconds}s")
        hastenableRetryDue = if (hastenable) timeSource.markNow() + delayFor else null
        retryJob = scope.launch {
            delay(delayFor)
            retryJob = null
            hastenableRetryDue = null
            reopen()
        }
    }

    /**
     * Brings a backoff forward for a notification: the watch may well be back, and a ringing
     * call cannot wait minutes. Not sooner than [reconnectBackoff] after a dial that failed or a
     * link that broke, so a watch that is still away, or still failing, is not dialled back to back.
     */
    private fun hastenReconnect() {
        val due = hastenableRetryDue ?: return
        val earliest = lastFailure?.plus(reconnectBackoff)
        val wait = if (earliest == null) Duration.ZERO else maxOf(Duration.ZERO, -earliest.elapsedNow())
        if (wait >= -due.elapsedNow()) return
        GarminLog.log("[GARMIN-NOTIFY] a notification is waiting; reconnecting sooner")
        scheduleReconnect(after = wait, hastenable = true)
    }

    private fun nextBackoff(): Duration {
        backoff = if (backoff == Duration.ZERO) {
            reconnectBackoff
        } else {
            val doubled = backoff * 2
            if (doubled > maxReconnectBackoff) maxReconnectBackoff else doubled
        }
        return backoff
    }

    /** Opens the link again whether or not anything is queued. */
    private suspend fun reopen() {
        if (disposed || connecting) return
        if (link?.isOpen == true) return
        if (queue.isEmpty()) openHeld() else openAndDrain()
    }

    /** The no-traffic path into [openAndDrain]. */
    private suspend fun openHeld() {
        queue.add(Pending.KeepAlive)
        openAndDrain()
    }

    private suspend fun drain() {
        val current = link
        if (current == null || !current.isOpen) return
        while (queue.isNotEmpty()) {
            val item = queue.removeAt(0)
            val sent = runSuspendCatching {
                when (item) {
                    Pending.KeepAlive -> return@runSuspendCatching
                    is Pending.Post -> current.push(item.notification)
                    is Pending.Withdraw -> current.withdraw(item.id)
                }
                brokeBeforeSending = false
            }
            val error = sent.exceptionOrNull() ?: continue
            // A send that fails is a broken link, not a bad notification. Logged and dropped,
            // it was lost, and the link stayed up, so every later one was lost the same way.
            GarminLog.log("[GARMIN-NOTIFY] the link could not carry a notification; reconnecting: $error")
            queue.add(0, item)
            lastFailure = timeSource.markNow()
            val redial = if (brokeBeforeSending) null else brokenLinkRedial
            brokeBeforeSending = true
            closeLink(reconnect = true, after = redial)
            return
        }
    }

    /** Drops the link. [reconnect] false is only for [dispose]. */
    private suspend fun closeLink(reconnect: Boolean = false, after: Duration? = null) {
        val current = link
        link = null

        // Take back anything the link accepted but never announced, so the
        // notification the link was opened for survives into the next one.
        if (current != null) {
            val unsent = current.handler.held
            if (unsent.isNotEmpty()) {
                GarminLog.log(
                    "[GARMIN-NOTIFY] re-queueing ${unsent.size} notification(s) " +
                        "the watch never subscribed for",
                )
                queue.addAll(0, unsent.map { Pending.Post(it) })
            }
        }
        // closeLink can run inside the renewal loop or the gone listener; a job
        // must not cancel itself mid-teardown.
        cancelUnlessSelf(renewJob)
        renewJob = null
        cancelUnlessSelf(goneJob)
        goneJob = null
        // Teardown that must finish: cancellation is swallowed here on purpose.
        if (current != null) runCatching { current.close() }
        lease.release(address, GarminRadioOwners.NOTIFICATIONS)

        if (!reconnect || disposed) {
            finishIfIdle()
            return
        }
        scheduleReconnect(after)
    }

    private suspend fun cancelUnlessSelf(job: Job?) {
        if (job == null) return
        if (job === coroutineContext[Job]) return
        job.cancel()
    }

    private fun finishIfIdle() {
        if (disposed) return
        if (link != null || connecting) return
        if (retryJob != null) return
        onIdle?.invoke()
    }

    /** Closes everything. Idempotent; the forwarder is unusable afterwards. */
    fun dispose() {
        scope.launch {
            if (disposed) return@launch
            disposed = true
            coalesceJob?.cancel()
            coalesceDeadlineJob?.cancel()
            retryJob?.cancel()
            retryJob = null
            hastenableRetryDue = null
            cancelUnlessSelf(renewJob)
            queue.clear()
            closeLink()
        }
    }

    /** One queued instruction: announce a notification, or withdraw one. */
    private sealed interface Pending {
        data class Post(val notification: GarminNotification) : Pending
        data class Withdraw(val id: Long) : Pending

        /** Carries nothing. Lets the connect path re-establish a held link with an empty queue. */
        data object KeepAlive : Pending
    }
}

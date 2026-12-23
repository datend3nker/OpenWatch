package tech.mmarca.openwatch.devices.garmin

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Drives one GFDI sync: handshake, directory listing, downloads, archive.
 * Transport-free: it takes decoded frames and emits frames to send.
 */
public class GarminSession(
    /** Owns the grace timer. Inject a test scope for virtual time. */
    private val scope: CoroutineScope,
    /** Sends one GFDI frame to the transport. */
    private val send: suspend (ByteArray) -> Unit,
    private val bluetoothName: String,
    private val manufacturer: String,
    private val model: String,
    /** Dedup keys already imported. A stale set only costs airtime. */
    private val alreadySynced: Set<String> = emptySet(),
    private val onProgress: ((GarminSyncProgress) -> Unit)? = null,
    /**
     * Called with each file before it is archived on the watch.
     * If this throws the file is not archived, so the next sync retries it.
     */
    private val onFileDownloaded: (suspend (GarminDownloadedFile) -> Unit)? = null,
    /** How long a sync waits, once its listing is worked through, for a late SYNCHRONIZATION announcement. */
    private val emptyGrace: Duration = 6.seconds,
    /** How long a FILTER or download request may go unanswered. */
    private val responseTimeout: Duration = 10.seconds,
    /**
     * Wider than [responseTimeout]: an Instinct 2X spends about 16 s on
     * startup protobuf talk before it lists.
     */
    private val directoryResponseTimeout: Duration = 30.seconds,
    /** How long a transfer may go without a chunk before it is given up. */
    private val transferInactivityTimeout: Duration = 15.seconds,
    /**
     * Keep answering the watch after the sync finished. An unanswered message
     * is retransmitted on a timer and eventually takes the link down.
     */
    private val keepAnsweringAfterSync: Boolean = false,
    /** A held link's owner. Null on a sync, settings or find session: they never hand off. */
    private val heldSyncOwner: GarminHeldSyncOwner? = null,
    /** What the owner provides for the watch's asks. */
    private val hooks: GarminSessionHooks = GarminSessionHooks(),
    /** False for sessions that act rather than collect, such as find-my-watch. */
    private val syncFiles: Boolean = true,
    /**
     * Forwards phone notifications, or null. Null keeps the subscription reply
     * DISABLED. Pass syncFiles = false with it: a file transfer dies when the
     * notification link closes.
     */
    private val notifications: GarminNotificationsHandler? = null,
    /** Where the steps of the file protocol are noted for the wearer to copy. Null notes nothing. */
    private val trace: GarminSyncTrace? = null,
    /** What the watch says over the FileSync service on this link, for whoever pulls from it. */
    public val fileSync: GarminFileSyncNotices = GarminFileSyncNotices(),
    /** A sync reads the whole directory once for workouts recorded since then that it does not hold. Null never does. */
    private val wholeDirectorySince: Instant? = null,
) {

    /** What the watch can do. Empty until the handshake reaches CONFIGURATION. */
    public var capabilities: Set<GarminCapability> = emptySet()
        private set

    /** Whether the post-capabilities start-up sequence has gone out. */
    private var initialised = false

    /** Capabilities a watch declares as FIT records, when it sends no CONFIGURATION. */
    private val fitCapabilities = GarminFitCapabilities()

    /** Whether weather has been pushed this session. */
    private var weatherPushed = false

    /**
     * Pushes weather on the first capability exchange that declares it. The
     * watch only asks while connected, links are short, and it caches the push.
     */
    private suspend fun pushWeatherOnce() {
        if (weatherPushed || GarminCapability.WEATHER_CONDITIONS !in capabilities) return
        weatherPushed = true
        responders.pushWeatherIfSupported(capabilities)
    }

    /** Protobuf exchanges on the same link. Lazy, so unused sessions pay nothing. */
    public val protobuf: GarminProtobufTransport by lazy { GarminProtobufTransport(send = send) }

    /** Phone-to-watch file uploads on the same link. */
    public val uploads: GarminFileUploader by lazy { GarminFileUploader(send = send) }

    private val doneDeferred = CompletableDeferred<List<GarminDownloadedFile>>()

    /** Files fetched this run, handed to the importer when the sync completes. */
    private val downloaded = mutableListOf<GarminDownloadedFile>()

    /** Entries still to fetch, filled from the directory. */
    private val queue = mutableListOf<GarminDirectoryEntry>()

    /** How the watch introduced itself, once it has. */
    public var deviceInformation: GarminDeviceInformation? = null
        private set

    /** The file types the watch offered. */
    public var supportedTypes: List<GarminSupportedFileType> = emptyList()
        private set

    /** The transfer in flight, or null between files. */
    private var active: ActiveDownload? = null

    /** True once the directory is fetched. */
    private var directoryFetched = false

    /**
     * The last legacy directory parsed as whole 16-byte records. A FileSync
     * failure is then non-fatal.
     */
    public var hasValidDirectoryListing: Boolean = false
        private set

    /** Records in the last legacy directory, wanted or not. Non-zero proves legacy works. */
    public var directoryRecordCount: Int = 0
        private set

    /** A held link is mid-transfer. The forwarder keeps the radio for it, up to its own limit. */
    public val isSynchronizationTransferActive: Boolean
        get() = handoffAfterDirectory

    private var awaitingFilterAck = false

    /** What this sync's listings queued, and whether the watch announced data during one. */
    private val passes = GarminListingPasses(wholeSince = wholeDirectorySince)

    /** Files the watch listed and then did not hand over. They stay on it for the next sync. */
    public var notTransferred: Int = 0
        private set

    private fun note(line: String) {
        trace?.add(if (syncFiles) GarminSyncTrace.SYNC else GarminSyncTrace.HELD, line)
    }

    /** Where the file protocol stands, for a trace line about something the watch sent unasked. */
    private val traceState: String
        get() = when {
            finished -> "sealed"
            timers.graceArmed -> "waiting"
            active?.entry?.type == GarminFileType.DIRECTORY || awaitingFilterAck -> "listing"
            active != null || queue.isNotEmpty() -> "downloading"
            else -> "idle"
        }

    /** The FILTER before the first listing is outstanding. Refusal or silence lists anyway. */
    private var initialFilterPending = false

    private var handoffAfterDirectory = false

    private var finished = false

    /**
     * Why the sync ended early, or null. Also recorded after [finished], so a
     * link drop during the FileSync fallback still reads as an interruption.
     */
    public var abortReason: String? = null
        private set
    private var filesTotal = 0

    /** Everything downloaded, or the protocol error that ended the sync. */
    public val done: Deferred<List<GarminDownloadedFile>> get() = doneDeferred

    private fun report(phase: GarminSyncPhase, file: String? = null) {
        onProgress?.invoke(
            GarminSyncProgress(
                phase = phase,
                filesTotal = filesTotal,
                filesDone = downloaded.size,
                currentFile = file,
            ),
        )
    }

    private val responders by lazy { GarminSessionResponders(scope, send, protobuf, hooks) }

    public fun start() {
        protobuf.onServiceRequest = { requestId, payload ->
            fileSync.read(payload)?.let { notice ->
                // This hook runs inside frame handling, which holds the mutex already.
                scope.launch { mutex.withLock { onFileSyncAnnouncement(notice) } }
            }
            responders.handleServiceRequest(requestId, payload)
        }
        report(GarminSyncPhase.HANDSHAKE)
    }

    /** Serialises frame handling. Dispatch suspends on sends, so frames must not interleave. */
    private val mutex = Mutex()

    private val timers = GarminStageTimers(scope, mutex)

    /** Feeds one decoded frame in. Late frames after completion are ignored. */
    public suspend fun handleFrame(frame: GarminGfdiFrame) {
        mutex.withLock { handleFrameSerially(frame) }
    }

    private suspend fun handleFrameSerially(frame: GarminGfdiFrame) {
        if (finished && !keepAnsweringAfterSync) return
        try {
            // Ack first, or the watch retransmits.
            // Self-acknowledged types get their own response instead.
            if (frame.messageType !in garminSelfAcknowledgedTypes) {
                send(buildGenericAck(frame.messageType))
            }
            if (protobuf.handleInbound(frame)) return
            val message = decodeGarminMessage(frame)
            // A sealed result must not be reopened by a late listing or announcement.
            if ((finished || abortReason != null) && message.drivesFileSync) return
            dispatch(message)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (finished) {
                // Past the sync there is no result to fail, but a listening pass must log this.
                GarminLog.log("[GARMIN-LISTEN] frame ${frame.messageType} threw: $error")
                return
            }
            if (!syncFiles) {
                // A held link outlives one bad frame; only its transfer is lost.
                GarminLog.log("[GARMIN-LISTEN] frame ${frame.messageType} threw: $error")
                cancelTransfer("frame ${frame.messageType} threw: $error")
                return
            }
            fail(error)
        }
    }

    private suspend fun dispatch(message: GarminInboundMessage) {
        when (message) {
            is GarminDeviceInformation -> {
                deviceInformation = message
                GarminLog.log(
                    "[GARMIN-SYNC] device ${message.deviceName} " +
                        "${message.deviceModel} sw=${message.softwareVersionText} " +
                        "maxPacket=${message.maxPacketSize}",
                )
                note("watch product=${message.productNumber} sw=${message.softwareVersionText}")
                send(
                    buildDeviceInformationResponse(
                        incoming = message,
                        bluetoothName = bluetoothName,
                        manufacturer = manufacturer,
                        model = model,
                    ),
                )
                // Nothing else yet: older firmware ignores requests sent before
                // the capability exchange. The rest goes out on CONFIGURATION.
            }

            is GarminAuthNegotiation -> send(buildAuthNegotiationResponse(message))

            is GarminConfiguration -> {
                // Answer the capabilities exchange; a bare ACK stalls the watch.
                // The bitmap decides whether settings live on the watch or in a FIT file.
                capabilities = GarminCapability.decode(message.capabilityBits)
                GarminLog.log(
                    "[GARMIN-SYNC] configuration: " +
                        "${message.capabilityBits.size}B, " +
                        "${capabilities.size} capabilities",
                )
                GarminLog.log(
                    "[GARMIN-CAPS] ${capabilities.joinToString(", ") { it.wireName }}",
                )
                send(buildConfigurationResponse())
                // Some watches send CONFIGURATION again mid-session. Every one is
                // answered; the start-up sequence runs once.
                completeInitialisation()
            }

            is GarminFitDefinition -> {
                send(buildFitStatus(GarminMessageId.FIT_DEFINITION))
                fitCapabilities.define(message.payload)
            }

            is GarminFitData -> {
                send(buildFitStatus(GarminMessageId.FIT_DATA))
                fitCapabilities.capabilitiesIn(message.payload)?.let { onFitCapabilities(it) }
            }

            is GarminNotificationSubscription -> responders.handleNotificationSubscription(message, notifications)

            is GarminNotificationControl -> {
                // Status before answer. Safe only while no control request can fail.
                send(buildNotificationControlStatus())
                notifications?.handleControl(message)
            }

            is GarminNotificationDataStatus -> notifications?.handleDataStatus(message)

            is GarminSupportedFileTypes -> {
                supportedTypes = message.types
                // The raw pairs are the ground truth for which file type codes a watch offers.
                GarminLog.log(
                    "[GARMIN-SYNC] watch supports ${message.types.size} types: " +
                        message.types.joinToString(", ") {
                            "${it.dataType}/${it.subType}:${it.name}"
                        },
                )
                // FILTER first: without it a vívoactive 5 listed nothing while holding sleep data.
                // The listing waits for the answer, so the two cannot race.
                if (!syncFiles) return
                // An announcement can start the listing before this answer comes.
                if (active != null || directoryFetched) return
                report(GarminSyncPhase.LISTING)
                initialFilterPending = true
                // One FILTER: an announcement may already have sent it.
                if (!awaitingFilterAck) startListing()
            }

            is GarminDownloadRequestStatus -> onDownloadStatus(message)

            is GarminFileTransferData -> onFileChunk(message)

            is GarminCreateFileStatus -> uploads.onCreateFileStatus(message)

            is GarminUploadRequestStatus -> uploads.onUploadRequestStatus(message)

            is GarminFileTransferDataStatus -> uploads.onDataStatus(message)

            is GarminSynchronization -> {
                // The watch announcing what it holds. Filter, then list.
                GarminLog.log(
                    "[GARMIN-SYNC] synchronization type=${message.syncType} " +
                        "bits=${message.setBits} proceed=${message.shouldProceed}",
                )
                note(GarminSyncTrace.announced(message, traceState))
                if (message.shouldProceed) {
                    if (syncFiles) onAnnouncedDuringSync() else announceOnHeldLink()
                }
            }

            is GarminGenericStatus -> {
                // A NAK is the only visible sign the watch rejected a request.
                if (message.status != GarminStatus.ACK) {
                    GarminLog.log(
                        "[GARMIN-SYNC] NAK ${message.status.name} for " +
                            "message ${message.originalMessageType}",
                    )
                    if (message.originalMessageType == GarminMessageId.RESPONSE) {
                        protobuf.handleAckRejected(message.status)
                    }
                    if (message.originalMessageType == GarminMessageId.FILTER && awaitingFilterAck) {
                        awaitingFilterAck = false
                        cancelStageTimeout()
                        note("filter refused")
                        if (initialFilterPending) {
                            // A watch that refuses the first FILTER still lists.
                            initialFilterPending = false
                            GarminLog.log("[GARMIN-SYNC] filter refused; listing anyway")
                            requestDirectory()
                        } else if (syncFiles && active == null && queue.isEmpty()) {
                            complete()
                        }
                    }
                    return
                }
                if (message.originalMessageType == GarminMessageId.FILTER) {
                    GarminLog.log("[GARMIN-SYNC] filter accepted")
                    note("filter accepted")
                    if (awaitingFilterAck) {
                        // Only the timer of a FILTER that is waited for: an answer nobody waits for must not end a transfer's.
                        cancelStageTimeout()
                        awaitingFilterAck = false
                        initialFilterPending = false
                        if (!syncFiles) {
                            GarminLog.log(
                                "[GARMIN-LISTEN] filter accepted; reading directory before handoff",
                            )
                            handoffAfterDirectory = true
                            directoryFetched = false
                            requestDirectory()
                            return
                        }
                        if (active != null || queue.isNotEmpty()) {
                            // Never over a transfer: the listing waits for the pass to end.
                            passes.announced()
                            active?.let { armTransferInactivityTimeout(it) }
                            return
                        }
                        directoryFetched = false
                        report(GarminSyncPhase.LISTING)
                        requestDirectory()
                    }
                }
                if (message.originalMessageType == GarminMessageId.FIT_DEFINITION) {
                    responders.onFitDefinitionAccepted()
                }
            }

            is GarminProtobufStatus -> protobuf.handleStatus(message)

            is GarminCurrentTimeRequest -> responders.handleCurrentTime(message)

            is GarminWeatherRequest -> responders.handleWeatherRequest(message)

            is GarminFindMyPhoneRequest -> responders.handleFindPhone(message)

            is GarminFindMyPhoneCancel -> responders.handleFindPhoneCancel()

            is GarminMusicCapabilitiesRequest -> responders.handleMusicCapabilities()

            is GarminMusicControl -> responders.handleMusicControl(message)

            is GarminFileAvailable -> onFileAvailable(message.entry)

            is GarminUnhandledMessage -> {
                // Type and length only. The payload can carry notification text, locations or credentials.
                GarminLog.log(
                    "[GARMIN-SYNC] unhandled message " +
                        "${message.messageType} (${message.payload.size}B)",
                )
            }
        }
    }

    /**
     * The companion's post-capabilities sequence, once per session: the file
     * types ask, the settings, the clock, then SYNC_READY. The watch serves
     * no files until it knows what we support.
     */
    private suspend fun completeInitialisation() {
        if (initialised) {
            pushWeatherOnce()
            return
        }
        initialised = true
        send(buildSupportedFileTypesRequest())
        send(buildConnectionDeviceSettings())
        if (hooks.setupWizardPending || GarminCapability.REQUEST_PAIR_FLOW in capabilities) {
            // Fresh watch on the pairing wizard: the trio a companion sends on first connect.
            GarminLog.log("[GARMIN-SYNC] fresh watch asked for the pair flow; completing setup")
            send(buildSystemEvent(GarminSystemEventType.PAIR_COMPLETE))
            send(buildSystemEvent(GarminSystemEventType.SYNC_COMPLETE))
            send(buildSystemEvent(GarminSystemEventType.SETUP_WIZARD_COMPLETE))
            hooks.onSetupWizardCompleted?.invoke()
        }
        // The clock nudge a companion sends on every connection.
        send(buildSystemEvent(GarminSystemEventType.TIME_UPDATED))
        // Unconditional: older firmware waits for it before it subscribes
        // for notifications or lists files, whatever it said about file types.
        send(buildSystemEvent(GarminSystemEventType.SYNC_READY))
        if (hooks.hostForeground?.invoke() == true) {
            GarminLog.log("[GARMIN-SYNC] telling the watch the app is in the foreground")
            notifyHostForeground(true)
        }
        hooks.onHandshakeReady?.invoke()
        pushWeatherOnce()
    }

    /**
     * Capabilities a watch declares as FIT records instead of a CONFIGURATION
     * message. Without this the handshake waits on a message that never
     * comes. A configured watch keeps its bitmap.
     */
    private suspend fun onFitCapabilities(declared: Set<GarminCapability>) {
        if (initialised) return
        capabilities = declared
        GarminLog.log("[GARMIN-CAPS] from FIT: ${declared.joinToString(", ") { it.wireName }}")
        completeInitialisation()
    }

    private suspend fun requestDirectory() {
        active = ActiveDownload.directory()
        armStageTimeout(directoryResponseTimeout, GarminSyncTimeout.directory(directoryResponseTimeout))
        send(buildDownloadRequest(fileIndex = 0))
    }

    private suspend fun onDownloadStatus(status: GarminDownloadRequestStatus) {
        val current = active ?: return // Status for a transfer we already abandoned.
        cancelStageTimeout()

        if (!status.canProceed) {
            GarminLog.log(
                "[GARMIN-SYNC] download refused for index " +
                    "${current.entry.fileIndex}: ${status.downloadStatus.name}",
            )
            note("refused ${GarminSyncTrace.code(current.entry)} ${status.downloadStatus.name}")
            // One unreadable file must not end the sync. A refused root directory would:
            // nothing else sets directoryFetched, so the sync would hang until its global timeout.
            active = null
            if (current.entry.type == GarminFileType.DIRECTORY) {
                directoryFetched = true
                if (handoffAfterDirectory) {
                    // A watch that refuses its own directory cannot be listed here.
                    handoffAfterDirectory = false
                    heldSyncOwner?.needsFullSync()
                } else {
                    complete()
                }
            } else {
                notTransferred += 1
                next()
            }
            return
        }
        current.begin(status.maxFileSize)
        // A zero-length file completes as soon as its size is known.
        if (current.isComplete) {
            active = null
            onFileComplete(current)
        } else {
            armTransferInactivityTimeout(current)
        }
    }

    private suspend fun onFileChunk(chunk: GarminFileTransferData) {
        val current = active ?: return

        val appended = current.append(chunk)
        if (!appended) {
            // CRC or offset mismatch: abandon this file, keep the sync.
            GarminLog.log(
                "[GARMIN-SYNC] chunk rejected for index " +
                    "${current.entry.fileIndex}; skipping file",
            )
            note("chunk rejected ${GarminSyncTrace.code(current.entry)}")
            if (current.entry.type != GarminFileType.DIRECTORY) notTransferred += 1
            active = null
            cancelStageTimeout()
            next()
            return
        }

        armTransferInactivityTimeout(current)
        send(buildFileTransferDataAck(current.received))
        if (!current.isComplete) return

        active = null
        cancelStageTimeout()
        onFileComplete(current)
    }

    private suspend fun onFileComplete(finishedDownload: ActiveDownload) {
        val bytes = finishedDownload.bytes

        if (finishedDownload.entry.type == GarminFileType.DIRECTORY) {
            directoryFetched = true
            val listing = GarminDirectory.parseWithDiagnostics(bytes)
            if (!passes.listingAll) {
                // The whole directory proves nothing about what the watch offers as new.
                hasValidDirectoryListing = listing.isStructurallyValid
                directoryRecordCount = listing.totalRecords
                fileSync.listed(listing.entries)
            }
            val owner = heldSyncOwner
            if (handoffAfterDirectory && owner != null) {
                GarminLog.log(
                    "[GARMIN-LISTEN] handoff directory ${bytes.size}B " +
                        listing.describe(),
                )
                // Read now, not at link open: a manual sync may have run since.
                val held = owner.alreadySyncedKeys()
                val fresh = listing.entries.filter { entry ->
                    val key = entry.dedupKey
                    key == null || key !in held
                }
                note(GarminSyncTrace.listing(listing, fresh))
                queue.clear()
                queue.addAll(fresh)
                filesTotal = fresh.size
                GarminLog.log("[GARMIN-LISTEN] downloading ${fresh.size} file(s) on filtered link")
                report(GarminSyncPhase.DOWNLOADING)
                next()
                return
            }
            // Without what an earlier pass of this sync queued: a second listing fetches nothing twice.
            val fresh = passes.take(listing, alreadySynced, ::note)
            queue.clear()
            queue.addAll(fresh)
            filesTotal = downloaded.size + fresh.size
            // Raw counts and rejected type codes tell the causes of "0 files" apart.
            GarminLog.log(
                "[GARMIN-SYNC] directory ${bytes.size}B " +
                    "${listing.describe()} new=${fresh.size}",
            )
            report(GarminSyncPhase.DOWNLOADING)
            next()
            return
        }

        val file = GarminDownloadedFile(entry = finishedDownload.entry, bytes = bytes)
        downloaded.add(file)
        GarminLog.log(
            "[GARMIN-SYNC] got ${finishedDownload.entry.type.label} " +
                "index=${finishedDownload.entry.fileIndex} bytes=${bytes.size}",
        )
        note("got ${GarminSyncTrace.code(finishedDownload.entry)}")

        // Persist first, archive second. Archiving is irreversible.
        var safeToArchive = true
        val owner = heldSyncOwner
        val keep: (suspend (GarminDownloadedFile) -> Unit)? =
            if (syncFiles || owner == null) onFileDownloaded else owner::keep
        if (keep != null) {
            try {
                keep(file)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                safeToArchive = false
                GarminLog.log(
                    "[GARMIN-SYNC] not archiving index=" +
                        "${finishedDownload.entry.fileIndex}: could not keep a copy ($error)",
                )
            }
        }
        if (safeToArchive) {
            send(buildSetFileFlags(finishedDownload.entry.fileIndex, GarminFileFlag.ARCHIVE))
        }
        next()
    }

    /** Sends what the phone is playing. Dropped before the handshake: the watch ignores it. */
    public suspend fun pushMusic(state: GarminMusicState) {
        if (!initialised) return
        send(buildMusicEntityUpdate(state))
    }

    /**
     * Tells the watch whether the app is in the foreground. The watch defers
     * online errands, weather included, until it believes someone is listening.
     */
    public suspend fun notifyHostForeground(foreground: Boolean) {
        send(
            buildSystemEvent(
                if (foreground) {
                    GarminSystemEventType.HOST_DID_ENTER_FOREGROUND
                } else {
                    GarminSystemEventType.HOST_DID_ENTER_BACKGROUND
                },
            ),
        )
    }

    /**
     * A file announced mid-session. Pulled now while the sync is live,
     * otherwise left for the next sync.
     */
    private suspend fun onFileAvailable(entry: GarminDirectoryEntry) {
        note("file announced ${GarminSyncTrace.code(entry)} while=$traceState")
        if (finished || !syncFiles) {
            GarminLog.log(
                "[GARMIN-LISTEN] watch announced ${entry.type.label} " +
                    "index=${entry.fileIndex}",
            )
            heldSyncOwner?.needsFullSync()
            return
        }
        val key = entry.dedupKey
        if (key != null && key in alreadySynced) {
            GarminLog.log(
                "[GARMIN-SYNC] announced ${entry.type.label} already held; not downloading",
            )
            return
        }
        if (queue.any { it.fileIndex == entry.fileIndex } ||
            active?.entry?.fileIndex == entry.fileIndex ||
            !passes.queue(entry)
        ) {
            return
        }
        GarminLog.log(
            "[GARMIN-SYNC] watch announced ${entry.type.label} index=${entry.fileIndex}",
        )
        queue.add(entry)
        filesTotal += 1
        // This is what the grace wait was for; the timer must not seal the result mid-download.
        timers.cancelGrace()
        if (directoryFetched && active == null) {
            next()
        }
    }

    /** Starts the next queued file, or finishes the sync when the queue is empty. */
    private suspend fun next() {
        if (!directoryFetched) return // Still waiting on the listing.
        if (queue.isEmpty()) {
            if (handoffAfterDirectory) {
                handoffAfterDirectory = false
                directoryFetched = false
                val batch = downloaded.toList()
                downloaded.clear()
                filesTotal = 0
                GarminLog.log(
                    "[GARMIN-LISTEN] filtered sync complete: ${batch.size} files",
                )
                note("pulled files=${batch.size}")
                if (batch.isEmpty() && directoryRecordCount == 0) {
                    // The watch lists nothing the legacy way: a full sync can fall back to FileSync.
                    GarminLog.log("[GARMIN-LISTEN] empty legacy listing; handing to owner for a full sync")
                    heldSyncOwner?.needsFullSync()
                } else {
                    heldSyncOwner?.imported(batch)
                }
                return
            }
            if (passes.takeExtraPass()) {
                // The watch announced data while this pass ran: what it holds now may be more.
                GarminLog.log("[GARMIN-SYNC] the watch announced data during the pass; listing again")
                note("listing again")
                startListing()
                return
            }
            if (passes.takeWholePass()) {
                // For a workout the watch marks synced that the phone never got. Not seen to list one yet (#144).
                note("listing all")
                startListing(all = true)
                return
            }
            complete()
            return
        }
        val entry = queue.removeAt(0)
        active = ActiveDownload(entry = entry)
        report(GarminSyncPhase.DOWNLOADING, file = entry.type.label)
        armStageTimeout(responseTimeout, GarminSyncTimeout.download(entry.type.label, responseTimeout))
        send(buildDownloadRequest(fileIndex = entry.fileIndex))
    }

    private var graceUsed = false

    private fun armTransferInactivityTimeout(download: ActiveDownload) {
        armStageTimeout(
            transferInactivityTimeout,
            GarminSyncTimeout.transfer(download.entry.type.label, transferInactivityTimeout),
        )
    }

    private fun armStageTimeout(duration: Duration, reason: String) {
        timers.armStage(duration) { onStageTimeout(reason) }
    }

    private suspend fun onStageTimeout(reason: String) {
        if (finished) return
        if (syncFiles && awaitingFilterAck && initialFilterPending) {
            // A watch that ignores the first FILTER still lists.
            awaitingFilterAck = false
            initialFilterPending = false
            GarminLog.log("[GARMIN-SYNC] filter unanswered; listing anyway")
            note("filter unanswered")
            requestDirectory()
            return
        }
        if (syncFiles && passes.listingAll && active?.entry?.type == GarminFileType.DIRECTORY) {
            // The whole directory did not come. What the watch offered as new is the sync.
            active = null
            note("listing all unanswered")
            complete()
            return
        }
        if (syncFiles && awaitingFilterAck && directoryFetched) {
            // The watch did not answer the FILTER of a second listing. The first one stands.
            awaitingFilterAck = false
            GarminLog.log("[GARMIN-SYNC] filter unanswered; keeping the listing already read")
            note("filter unanswered")
            complete()
            return
        }
        // A sync ends on a stall. A held link only drops the transfer:
        // it must keep answering the watch, or the link dies with it.
        if (syncFiles) abort(reason) else cancelTransfer(reason)
    }

    /** Sends FILTER; its answer starts a listing, of the files the watch counts as new or of [all] it holds. */
    private suspend fun startListing(all: Boolean = false) {
        passes.listingAll = all
        awaitingFilterAck = true
        armStageTimeout(responseTimeout, GarminSyncTimeout.filter(responseTimeout))
        send(buildFilterMessage(all))
    }

    /**
     * The watch says it holds something, on a sync's own link. A listing that is about to be
     * read needs nothing more; one that is being read or worked through is followed by another
     * when it ends; otherwise the sync lists now, which also ends the wait for this very message.
     */
    private suspend fun onAnnouncedDuringSync() {
        timers.cancelGrace()
        when {
            awaitingFilterAck -> Unit
            active != null || queue.isNotEmpty() -> passes.announced()
            else -> startListing()
        }
    }

    private fun cancelStageTimeout() = timers.cancelStage()

    /** The watch said it holds new data. Filter, then list, on this same link. */
    private suspend fun announceOnHeldLink() {
        if (heldSyncOwner == null) {
            // A settings or find session: nobody to hand the files to.
            GarminLog.log("[GARMIN-LISTEN] sync data announced; no owner to hand it to")
            return
        }
        GarminLog.log("[GARMIN-LISTEN] sync data announced on held link; filtering before handoff")
        if (awaitingFilterAck || handoffAfterDirectory) return
        startListing()
    }

    /** A FileSyncService "new files" or "start sync" notice, the newer firmware's announcement. */
    private suspend fun onFileSyncAnnouncement(notice: GarminFileSyncProtocol.Notice) {
        note(GarminSyncTrace.notice(notice, traceState))
        GarminLog.log("[GARMIN-SYNC] FileSync notice: $notice")
        if (finished || abortReason != null) return
        if (syncFiles) {
            // A running sync lists the directory itself.
            GarminLog.log("[GARMIN-SYNC] watch announced new files over FileSync")
            return
        }
        announceOnHeldLink()
    }

    /**
     * Ends a held-link transfer without ending the session. Files already
     * persisted are handed to the owner; the link stays open and listening.
     */
    private fun cancelTransfer(reason: String) {
        val wasActive = handoffAfterDirectory || awaitingFilterAck || active != null
        val partial = downloaded.toList()
        handoffAfterDirectory = false
        awaitingFilterAck = false
        initialFilterPending = false
        directoryFetched = false
        active = null
        queue.clear()
        downloaded.clear()
        filesTotal = 0
        cancelStageTimeout()
        if (!wasActive) return
        GarminLog.log("[GARMIN-LISTEN] transfer cancelled: $reason")
        note("pull stopped ${GarminSyncTrace.reason(reason)} kept=${partial.size}")
        if (partial.isNotEmpty()) {
            GarminLog.log(
                "[GARMIN-LISTEN] importing ${partial.size} persisted file(s) after interruption",
            )
            heldSyncOwner?.imported(partial)
        }
    }

    private suspend fun complete() {
        if (finished) return
        if (!graceUsed) {
            // Once a sync, whatever the listing brought: a workout recorded away from the phone is announced seconds in.
            graceUsed = true
            GarminLog.log(
                "[GARMIN-SYNC] ${downloaded.size} file(s) so far; waiting " +
                    "${emptyGrace.inWholeSeconds}s in case the watch announces",
            )
            note("waiting for an announcement files=${downloaded.size}")
            // Settle the result here either way, or a failure would leave [done] pending.
            timers.armGrace(emptyGrace) {
                try {
                    finish()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    GarminLog.log("[GARMIN-SYNC] could not close out an empty sync: $error")
                    finished = true
                    doneDeferred.complete(downloaded.toList())
                }
            }
            return
        }
        finish()
    }

    private suspend fun finish() {
        if (finished) return
        finished = true
        timers.cancelAll()
        try {
            send(buildSystemEvent(GarminSystemEventType.SYNC_COMPLETE))
        } finally {
            // Settled even when this send throws on a dropped link. `finished` is already
            // set, so nothing else would: the result stayed pending and the radio with it.
            report(GarminSyncPhase.COMPLETE)
            GarminLog.log("[GARMIN-SYNC] complete: ${downloaded.size} files")
            note("complete files=${downloaded.size} notTransferred=$notTransferred")
            if (keepAnsweringAfterSync) {
                GarminLog.log("[GARMIN-LISTEN] sync done; still answering the watch")
            }
            doneDeferred.complete(downloaded.toList())
        }
    }

    private fun fail(error: Exception) {
        if (finished) return
        finished = true
        handoffAfterDirectory = false
        awaitingFilterAck = false
        initialFilterPending = false
        active = null
        cancelStageTimeout()
        report(GarminSyncPhase.FAILED)
        GarminLog.log("[GARMIN-SYNC] failed: $error")
        note("failed files=${downloaded.size}")
        if (downloaded.isEmpty()) {
            doneDeferred.completeExceptionally(error)
            return
        }
        // The watch archived each of these as it arrived and will not offer them again.
        // Hand them on, as abort() does, so they are still imported.
        abortReason = error.message ?: error.toString()
        queue.clear()
        doneDeferred.complete(downloaded.toList())
    }

    /** Ends the sync early. What was already downloaded is still returned. */
    public fun abort(reason: Any? = null) {
        protobuf.abort()
        uploads.abort()
        val message = reason?.toString() ?: "The Garmin session ended unexpectedly."
        if (finished) {
            if (abortReason == null) abortReason = message
            return
        }
        // A held link's partial batch is still imported; a sync's is returned below.
        if (!syncFiles) cancelTransfer(message)
        finished = true
        abortReason = message
        handoffAfterDirectory = false
        awaitingFilterAck = false
        initialFilterPending = false
        active = null
        queue.clear()
        timers.cancelAll()
        report(GarminSyncPhase.FAILED)
        GarminLog.log("[GARMIN-SYNC] aborted: $abortReason")
        if (syncFiles) note("stopped ${GarminSyncTrace.reason(message)} files=${downloaded.size}")
        doneDeferred.complete(downloaded.toList())
    }

}

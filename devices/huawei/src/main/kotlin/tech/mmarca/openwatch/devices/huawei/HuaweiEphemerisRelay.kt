package tech.mmarca.openwatch.devices.huawei

import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The satellite data a watch's GPS asks for, served from the package kept ([HuaweiEphemerisStore])
 * where the wearer switched it on ([HuaweiStore.sendsEphemeris]): as the vendor's app does
 * ([HuaweiEphemeris]), each kind the watch names and the package holds in the version it wants,
 * file by file. A watch that asks is noted either way, with the kind it wants where it said, so the
 * panel can show the switch and what to bring. A package older than [MAX_AGE] is not sent: the
 * watch does not check what it gets.
 *
 * Each step leaves a line in [HuaweiLog], with the time since the watch asked, and so does each
 * thing the watch says that is not answered: a watch that says its update timed out is far from
 * here, and what the wearer shares ([isSatelliteLogLine]) is all there is to read.
 */
@Singleton
class HuaweiEphemerisRelay(
    private val store: HuaweiStore,
    private val packages: HuaweiEphemerisStore,
    private val bridge: HuaweiBridgeSatellites,
    private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
    private val now: () -> Long,
) : HuaweiBandListener {

    @Inject
    constructor(
        store: HuaweiStore,
        packages: HuaweiEphemerisStore,
        bridge: HuaweiBridgeSatellites,
        @ApplicationScope scope: CoroutineScope,
        dispatchers: DispatcherProvider,
    ) : this(store, packages, bridge, scope, dispatchers, System::currentTimeMillis)

    private val log = HuaweiLog

    /** The transfer under way on each link: the package, the kind asked for, the watch's terms, the file being sent. */
    private class Transfer(val pack: HuaweiEphemerisPackage, val entry: HuaweiEphemerisPackage.Entry, val version: Int, val askedAt: Long) {
        var terms: HuaweiEphemeris.Terms? = null
        var file: Pair<String, ByteArray>? = null
        var sent = 0
    }

    private val transfers = ConcurrentHashMap<HuaweiLink, Transfer>()

    /** The kind asked for, in the package that holds it. */
    private class Found(val pack: HuaweiEphemerisPackage, val entry: HuaweiEphemerisPackage.Entry)

    /** The whole of both services: what is not answered is still written down. */
    override fun handles(packet: HuaweiPacket): Boolean =
        packet.serviceId == HuaweiEphemeris.SERVICE || packet.serviceId == HuaweiEphemeris.FILES

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        when {
            packet.isOf(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION) -> asked(device, link, packet.tlv())
            // An answer that came after its question stopped waiting, or a question not known.
            packet.serviceId == HuaweiEphemeris.SERVICE -> log.log("aGPS: ${name(packet)} not answered [${layout(packet)}]")
            else -> transfer(device, link, packet)
        }
    }

    private fun asked(device: BleSensorDevice, link: HuaweiLink, body: HuaweiTlv) {
        val operation = HuaweiEphemeris.operation(body)
        log.log("aGPS: the watch asks, operation $operation [${body.layout()}]")
        if (operation != HuaweiEphemeris.DOWNLOAD) return log.log("aGPS: not a download, not answered")
        transfers.remove(link)
        val askedAt = now()
        val previous = store.ephemerisAsked(device.id)?.second
        store.putEphemerisAsked(device.id, askedAt, previous)
        if (!store.sendsEphemeris(device.id)) return log.log("aGPS: not answered: switched off for this watch in OpenWatch")
        val kept = packages.read()
        val pack = kept?.takeIf { fresh(it.madeAtMillis, MAX_AGE) }
        if (kept != null && pack == null) log.log("aGPS: the imported package is ${minutesOld(kept.madeAtMillis)} min old, too old to send")
        val withBridge = bridge.installed()
        if (pack == null && !withBridge) {
            // The vendor's app is silent where it has nothing: so is the phone.
            return log.log("aGPS: not answered: no fresh package imported and no OpenBridge installed")
        }
        // Each ask is heard out, a repeat after "none" too: a GT 4 told "none" asks three times more and
        // then waits five minutes, half an hour, an hour. Told at its question that the phone cannot
        // download, it never came to those longer waits and asked every five minutes.
        scope.launch(dispatchers.io) { offer(device, link, pack, withBridge, askedAt) }
    }

    /** Says there is data, asks the watch which kind and version it wants, and says whether that is here. */
    private suspend fun offer(device: BleSensorDevice, link: HuaweiLink, pack: HuaweiEphemerisPackage?, withBridge: Boolean, askedAt: Long) {
        var step = "answering the watch"
        runSuspendCatching {
            link.send(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION, HuaweiEphemeris.answer(HuaweiEphemeris.OK))
            step = "asking what the watch wants"
            val consulted = link.request(HuaweiEphemeris.SERVICE, HuaweiEphemeris.CONSULT, HuaweiEphemeris.consult()).tlv()
            val (tag, version) = HuaweiEphemeris.wanted(consulted)
                ?: return@runSuspendCatching log.log("aGPS: the watch did not say what it wants [${consulted.layout()}]")
            store.putEphemerisAsked(device.id, askedAt, "$tag v$version")
            val seconds = HuaweiEphemeris.consultSeconds(consulted)
            log.log("aGPS: the watch wants $tag v$version${seconds?.let { ", word every $it s" }.orEmpty()}, ${since(askedAt)}")
            val fromPackage = pack?.entry(tag)?.takeIf { it.version == version }?.let { Found(pack, it) }
            if (pack != null && fromPackage == null) log.log("aGPS: the imported package has no $tag v$version")
            step = "waiting for OpenBridge"
            val found = fromPackage ?: if (withBridge) keepingWatchTold(link, seconds, askedAt) { bridgePackage(tag, version) } else null
            step = "telling the watch"
            if (found == null) {
                val answer = link.request(HuaweiEphemeris.SERVICE, HuaweiEphemeris.STATUS, HuaweiEphemeris.status(HuaweiEphemeris.NONE))
                return@runSuspendCatching log.log("aGPS: told the watch there is none (it answered ${code(answer)}), ${since(askedAt)}")
            }
            transfers[link] = Transfer(found.pack, found.entry, version, askedAt)
            val answer = link.request(HuaweiEphemeris.SERVICE, HuaweiEphemeris.STATUS, HuaweiEphemeris.status(HuaweiEphemeris.READY))
            log.log("aGPS: told the watch ${found.entry.files.size} file(s) are ready (it answered ${code(answer)}), ${since(askedAt)}")
        }.onFailure { log.log("aGPS: stopped while $step: ${it::class.simpleName}, ${since(askedAt)}") }
    }

    /**
     * Runs [work], telling the watch the phone is still at it while it lasts. The first word comes
     * soon ([FIRST_WORD_MILLIS]), not after a whole interval, and the gap is capped ([MAX_WORD_MILLIS]):
     * the watch asks to hear every so often (30 s on a GT 4), but a ~20 s first build of the predicted
     * orbits, told nothing in that time, saw the band drop the link before a single 30 s word was due.
     * A cached answer returns before the first word, so a quick one sends none.
     */
    private suspend fun <T> keepingWatchTold(link: HuaweiLink, seconds: Int?, askedAt: Long, work: suspend () -> T): T = coroutineScope {
        val cadence = ((seconds?.takeIf { it > 0 } ?: WORD_SECONDS) * 1_000L).coerceAtMost(MAX_WORD_MILLIS)
        val word = launch {
            var wait = cadence.coerceAtMost(FIRST_WORD_MILLIS)
            while (true) {
                delay(wait)
                runSuspendCatching { link.request(HuaweiEphemeris.SERVICE, HuaweiEphemeris.STATUS, HuaweiEphemeris.status(HuaweiEphemeris.WORKING)) }
                    .onSuccess { log.log("aGPS: told the watch it is still coming (it answered ${code(it)}), ${since(askedAt)}") }
                wait = cadence
            }
        }
        try {
            work()
        } finally {
            word.cancel()
        }
    }

    /**
     * What OpenBridge makes of the kind [tag] in [version], as a package: the broadcast kind
     * ([BRIDGE_TAG]) and the three-day predicted orbits ([PREDICTED_TAG]), each fresh. It is asked
     * only for those, once the watch has said which it wants; the outcome is noted for the panel.
     */
    private suspend fun bridgePackage(tag: String, version: Int): Found? = when {
        version != BRIDGE_VERSION -> null.also { log.log("aGPS: OpenBridge makes v$BRIDGE_VERSION only, not v$version, not asked") }
        tag.endsWith(BRIDGE_TAG) -> broadcastPackage(tag, version)
        PREDICTED_TAG in tag && SEVEN_DAYS !in tag -> predictedPackage(tag, version)
        else -> null.also { log.log("aGPS: OpenBridge does not make $tag, not asked") }
    }

    private suspend fun broadcastPackage(tag: String, version: Int): Found? {
        val started = now()
        val answer = bridge.agnss()
        if (answer is HuaweiBridgeAgnss.Missing) return null
        packages.noteBridge(answer, now())
        log.log("aGPS: OpenBridge answered in ${now() - started} ms: ${describe(answer)}")
        if (answer !is HuaweiBridgeAgnss.Ready) return null
        if (!fresh(answer.madeAtMillis, BRIDGE_MAX_AGE)) {
            log.log("aGPS: OpenBridge's file is ${minutesOld(answer.madeAtMillis)} min old, too old to send")
            return null
        }
        val entry = HuaweiEphemerisPackage.Entry(version, BRIDGE_FOLDER, listOf(BRIDGE_FILE))
        val pack = HuaweiEphemerisPackage(answer.madeAtMillis, mapOf(tag to entry), mapOf("$BRIDGE_FOLDER/$BRIDGE_FILE" to answer.file))
        return Found(pack, entry)
    }

    private suspend fun predictedPackage(tag: String, version: Int): Found? {
        val started = now()
        val answer = bridge.predicted()
        if (answer is HuaweiBridgePredicted.Missing) return null
        packages.notePredicted(answer, now())
        log.log("aGPS: OpenBridge answered in ${now() - started} ms: ${describe(answer)}")
        if (answer !is HuaweiBridgePredicted.Ready) return null
        if (!fresh(answer.madeAtMillis, PREDICTED_MAX_AGE)) {
            log.log("aGPS: OpenBridge's predicted orbits are ${minutesOld(answer.madeAtMillis)} min old, too old to send")
            return null
        }
        val entry = HuaweiEphemerisPackage.Entry(version, PREDICTED_FOLDER, answer.files.map { it.first })
        val pack = HuaweiEphemerisPackage(answer.madeAtMillis, mapOf(tag to entry), answer.files.associate { (name, bytes) -> "$PREDICTED_FOLDER/$name" to bytes })
        return Found(pack, entry)
    }

    private fun describe(answer: HuaweiBridgeAgnss): String = when (answer) {
        is HuaweiBridgeAgnss.Ready -> "a file of ${answer.file.size} byte(s), made ${minutesOld(answer.madeAtMillis)} min ago"
        HuaweiBridgeAgnss.Off -> "its satellite data is switched off"
        HuaweiBridgeAgnss.Failed -> "it could not make the file"
        HuaweiBridgeAgnss.Missing -> "not installed"
    }

    private fun describe(answer: HuaweiBridgePredicted): String = when (answer) {
        is HuaweiBridgePredicted.Ready ->
            "${answer.files.size} predicted file(s), ${answer.files.sumOf { it.second.size }} byte(s), " +
                "made ${minutesOld(answer.madeAtMillis)} min ago from Huawei's file ${answer.seedVersion}"
        HuaweiBridgePredicted.Off -> "its predicted orbits are switched off"
        HuaweiBridgePredicted.Old -> "it is too old to make predicted orbits"
        HuaweiBridgePredicted.Failed -> "it could not make predicted orbits that pass its check"
        HuaweiBridgePredicted.Missing -> "not installed"
    }

    private fun fresh(madeAtMillis: Long, maxAge: Duration): Boolean {
        val age = now() - madeAtMillis
        return age >= 0 && age <= maxAge.toMillis()
    }

    private fun minutesOld(madeAtMillis: Long): Long = (now() - madeAtMillis) / 60_000

    private fun since(askedAt: Long): String = "${now() - askedAt} ms after the watch asked"

    private suspend fun transfer(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        val transfer = transfers[link] ?: return log.log("aGPS: ${name(packet)} with no transfer under way, dropped [${layout(packet)}]")
        if (packet.commandId == HuaweiEphemeris.UNIT) {
            // The watch's word on the units it took: raw like them, a status where something went wrong.
            val code = runCatching { HuaweiTlv.parse(link.openRaw(packet.body)).int(0x7F) }.getOrNull()
            if (code != null && code != HuaweiEphemeris.OK) end(link, "the watch refused a part ($code)")
            return
        }
        val body = packet.tlv()
        when (packet.commandId) {
            HuaweiEphemeris.LIST -> {
                val kind = body.byte(0x02)
                val named = kind == HuaweiEphemeris.NAMED_FILES && transfer.version in KNOWN_VERSIONS
                link.send(HuaweiEphemeris.FILES, HuaweiEphemeris.LIST, if (named) HuaweiEphemeris.fileList(transfer.entry.files) else HuaweiEphemeris.answer(HuaweiEphemeris.REFUSED))
                if (!named) return end(link, "the watch asked for files of kind $kind, version ${transfer.version}")
                log.log("aGPS: the watch asks for the file list: ${transfer.entry.files.size} file(s), ${since(transfer.askedAt)}")
            }
            HuaweiEphemeris.TERMS -> {
                val terms = HuaweiEphemeris.terms(body)?.takeIf { it.kind == HuaweiEphemeris.NAMED_FILES }
                    ?: return end(link, "terms not taken (code ${body.int(0x7F)}, kind ${body.byte(0x06)}) [${body.layout()}]")
                transfer.terms = terms
                link.send(HuaweiEphemeris.FILES, HuaweiEphemeris.TERMS, HuaweiEphemeris.answer(HuaweiEphemeris.OK))
                log.log("aGPS: the watch's terms: units of ${terms.unitSize} byte(s), at most ${terms.maxPart} a part${body.int(0x05)?.let { ", its time $it" }.orEmpty()}")
            }
            HuaweiEphemeris.FILE_INFO -> {
                val name = body.string(0x01)
                val bytes = name?.takeIf { it in transfer.entry.files }?.let { transfer.pack.file(transfer.entry, it) }
                if (name == null || bytes == null || bytes.isEmpty()) {
                    link.send(HuaweiEphemeris.FILES, HuaweiEphemeris.FILE_INFO, HuaweiEphemeris.answer(HuaweiEphemeris.REFUSED))
                    return end(link, "a file asked for is not in the package")
                }
                transfer.file = name to bytes
                link.send(HuaweiEphemeris.FILES, HuaweiEphemeris.FILE_INFO, HuaweiEphemeris.fileInfo(bytes))
                log.log("aGPS: the watch asks about $name: ${bytes.size} byte(s)")
            }
            HuaweiEphemeris.PART -> {
                val (name, bytes) = transfer.file ?: return log.log("aGPS: a part asked for before its file, dropped")
                val terms = transfer.terms ?: return log.log("aGPS: a part asked for before the terms, dropped")
                val offset = body.int(0x02)?.takeIf { it in bytes.indices } ?: return end(link, "a part outside the file")
                if (body.string(0x01) != name) return end(link, "a part of another file")
                link.send(HuaweiEphemeris.FILES, HuaweiEphemeris.PART, HuaweiEphemeris.partAnswer(HuaweiEphemeris.storedName(device.address, name), offset))
                val units = HuaweiEphemeris.units(bytes, offset, terms)
                for (unit in units) link.sendRaw(HuaweiEphemeris.FILES, HuaweiEphemeris.UNIT, unit, link.isSealed)
                log.log("aGPS: part from $offset of ${bytes.size}: ${units.size} unit(s) sent")
            }
            HuaweiEphemeris.DONE -> {
                transfer.sent++
                transfer.file = null
                transfer.terms = null
                link.send(HuaweiEphemeris.FILES, HuaweiEphemeris.DONE, HuaweiEphemeris.answer(HuaweiEphemeris.OK))
                log.log("aGPS: file ${transfer.sent} of ${transfer.entry.files.size} sent (result ${body.byte(0x01)}), ${since(transfer.askedAt)}")
                if (transfer.sent >= transfer.entry.files.size) transfers.remove(link)
            }
            else -> log.log("aGPS: ${name(packet)} not known, not answered [${body.layout()}]")
        }
    }

    private fun end(link: HuaweiLink, why: String) {
        transfers.remove(link)
        log.log("aGPS: stopped: $why")
    }

    private fun name(packet: HuaweiPacket): String = "%02x/%02x".format(packet.serviceId, packet.commandId)

    /** A message's layout, never its bytes; a part of a file, which is raw, has none. */
    private fun layout(packet: HuaweiPacket): String =
        if (packet.isRaw) "raw" else runCatching { packet.tlv().layout() }.getOrDefault("unreadable")

    private fun code(answer: HuaweiPacket): String = runCatching { answer.tlv().int(0x7F) }.getOrNull()?.toString() ?: "no code"

    private companion object {
        /** The newest a package must be to be sent: the data in it ages by the hour. */
        val MAX_AGE: Duration = Duration.ofHours(2)

        /** OpenBridge's file: the broadcast kind, in the version other tools write it, under the name the watches ask for. */
        const val BRIDGE_TAG = "/HW_AGNSS"
        const val BRIDGE_VERSION = 3
        const val BRIDGE_FOLDER = "openbridge"
        const val BRIDGE_FILE = "HW_AGNSS_RTCM_33"

        /** OpenBridge gives a file again for a quarter of an hour; GLONASS's part of it is good for half an hour. */
        val BRIDGE_MAX_AGE: Duration = Duration.ofMinutes(30)

        /** The predicted orbits for three days, which OpenBridge makes from Huawei's file; the seven-day kind it does not make. */
        const val PREDICTED_TAG = "/HW_PGNSS_PRED"
        const val SEVEN_DAYS = "SEVEN"
        const val PREDICTED_FOLDER = "openbridge-predicted"

        /** OpenBridge makes a set for each two-hour slot; its first record is for the slot's end. */
        val PREDICTED_MAX_AGE: Duration = Duration.ofHours(2)

        /** How often a watch that does not say is told the phone is still working on it, as the vendor's app does. */
        const val WORD_SECONDS = 30

        /** The first "still coming" word comes this soon, so a slow build is not silent for a whole interval; a cached answer beats it and sends none. */
        const val FIRST_WORD_MILLIS = 4_000L

        /** The longest the watch is left without a word while the phone works, under the ~20 s a GT 4 was seen to drop the link in. */
        const val MAX_WORD_MILLIS = 10_000L

        /** The versions of the named-files transfer the vendor's app is known to serve. */
        val KNOWN_VERSIONS = 1..3
    }
}

/** A line of [HuaweiLog] that belongs to a watch's satellite data: the relay's own, or a message of either service. */
fun isSatelliteLogLine(line: String): Boolean = "aGPS:" in line || SatelliteMessage.containsMatchIn(line)

private val SatelliteMessage = Regex("""\b1[cf]/[0-9a-f]{2}\b""")

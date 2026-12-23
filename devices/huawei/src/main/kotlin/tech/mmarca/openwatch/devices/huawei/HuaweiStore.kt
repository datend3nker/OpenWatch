package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.wearlink.SecretSeal

/**
 * What the family keeps for a band, in the device's own state, so it goes with the device when
 * the device is removed: how the phone named itself to it, the key its pairing left (sealed),
 * the Huawei ID named for it (sealed), which radio it is reached on, what it is and what it can
 * do. The keys are stored: do not rename them.
 */
@Singleton
class HuaweiStore @Inject constructor(
    private val state: DeviceStateRepository,
    private val seal: SecretSeal,
) {

    /** How the phone named itself to the band when it paired; null for a band never paired. */
    fun identity(deviceId: String): HuaweiIdentity? {
        val parts = state.get(deviceId, KEY_IDENTITY)?.split('|') ?: return null
        if (parts.size != 3) return null
        return runCatching { HuaweiIdentity(parts[0], parts[1], parts[2]) }.getOrNull()
    }

    fun putIdentity(deviceId: String, identity: HuaweiIdentity) =
        state.put(deviceId, KEY_IDENTITY, listOf(identity.androidId, identity.address, identity.model.replace('|', ' ')).joinToString("|"))

    /** The key a pairing left, or null when none is kept or the one kept can no longer be opened. */
    fun key(deviceId: String): ByteArray? {
        val stored = state.get(deviceId, KEY_AUTH) ?: return null
        val hex = seal.open(stored) ?: return null
        return runCatching { hex.hexToByteArray() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Keeps [key], sealed where the platform gives a key to seal with. A new key is one the band has not refused. */
    fun putKey(deviceId: String, key: ByteArray) {
        val hex = key.toHexString()
        state.put(deviceId, KEY_AUTH, seal.seal(hex) ?: hex)
        putRefused(deviceId, false)
        putKeyRefusals(deviceId, 0)
    }

    /** The Huawei ID the wearer named for the band, when pairing it or in its settings, told to it at every session; null for none. */
    fun account(deviceId: String): String? = state.get(deviceId, KEY_ACCOUNT)?.let(seal::open)?.takeIf { it.isNotEmpty() }

    /** Keeps [account], sealed where the platform gives a key to seal with; null or empty keeps none. */
    fun putAccount(deviceId: String, account: String?) =
        state.put(deviceId, KEY_ACCOUNT, account?.takeIf { it.isNotEmpty() }?.let { seal.seal(it) ?: it })

    /** Whether the band refused the key kept for it at its last session: it was reset or paired elsewhere. */
    fun isRefused(deviceId: String): Boolean = state.get(deviceId, KEY_REFUSED) != null

    fun putRefused(deviceId: String, refused: Boolean) = state.put(deviceId, KEY_REFUSED, "1".takeIf { refused })

    /** How many sessions in a row the band refused the kept key: a band can refuse a good one for a while ([HuaweiSessions]). */
    fun keyRefusals(deviceId: String): Int = state.get(deviceId, KEY_KEY_REFUSALS)?.toIntOrNull() ?: 0

    fun putKeyRefusals(deviceId: String, refusals: Int) = state.put(deviceId, KEY_KEY_REFUSALS, refusals.takeIf { it > 0 }?.toString())

    /** Whether the band is reached over Bluetooth Classic's serial channel, not its GATT service. */
    fun isClassic(deviceId: String): Boolean = state.get(deviceId, KEY_TRANSPORT) != TRANSPORT_LE

    fun putClassic(deviceId: String, classic: Boolean) = state.put(deviceId, KEY_TRANSPORT, if (classic) TRANSPORT_BR else TRANSPORT_LE)

    /** What the band said it is at its last session. */
    fun bandInfo(deviceId: String): HuaweiBandInfo? {
        val model = state.get(deviceId, KEY_MODEL) ?: return null
        val software = state.get(deviceId, KEY_SOFTWARE) ?: return null
        return HuaweiBandInfo(model, software, hardwareVersion = null, name = state.get(deviceId, KEY_NAME))
    }

    fun putBandInfo(deviceId: String, info: HuaweiBandInfo) {
        state.put(deviceId, KEY_MODEL, info.model)
        state.put(deviceId, KEY_SOFTWARE, info.softwareVersion)
        state.put(deviceId, KEY_NAME, info.name)
    }

    /** What the band can do, as it said for the software it had then; [HuaweiCapabilities.NONE] before it was asked. */
    /** What the band said it can do, with the settings the wearer sends though it does not list them ([forced]). */
    fun capabilities(deviceId: String): HuaweiCapabilities =
        listedCapabilities(deviceId).plus(HuaweiBandSettings.FORCIBLE_SERVICE, forced(deviceId))

    /** What the band said it can do, as it said it. */
    fun listedCapabilities(deviceId: String): HuaweiCapabilities =
        state.get(deviceId, KEY_CAPABILITIES)?.let(HuaweiCapabilities::decode) ?: HuaweiCapabilities.NONE

    /** The settings ([HuaweiBandSettings.FORCIBLE]) the wearer has OpenWatch offer and send though the band does not list them. */
    fun forced(deviceId: String): Set<Int> =
        state.get(deviceId, KEY_FORCED)?.split(',')?.mapNotNull { it.toIntOrNull() }?.filter { it in HuaweiBandSettings.FORCIBLE }?.toSet().orEmpty()

    fun putForced(deviceId: String, commandId: Int, on: Boolean) {
        val forced = if (on) forced(deviceId) + commandId else forced(deviceId) - commandId
        state.put(deviceId, KEY_FORCED, forced.sorted().joinToString(",").ifEmpty { null })
    }

    /** The software the kept capabilities were asked under: another one is asked again. */
    fun capabilitiesSoftware(deviceId: String): String? = state.get(deviceId, KEY_CAPABILITIES_SOFTWARE)

    fun putCapabilities(deviceId: String, capabilities: HuaweiCapabilities, software: String) {
        state.put(deviceId, KEY_CAPABILITIES, capabilities.encode())
        state.put(deviceId, KEY_CAPABILITIES_SOFTWARE, software)
    }

    /** Whether the band was charging when it last said. */
    fun charging(deviceId: String): Boolean? = state.get(deviceId, KEY_CHARGING)?.let { it == "1" }

    fun putCharging(deviceId: String, charging: Boolean?) = state.put(deviceId, KEY_CHARGING, charging?.let { if (it) "1" else "0" })

    /** The start of the newest minute of the band's day data that was written, in epoch seconds. */
    fun dayCursor(deviceId: String): Long? = state.get(deviceId, KEY_DAY_CURSOR)?.toLongOrNull()

    fun putDayCursor(deviceId: String, epochSecond: Long) = state.put(deviceId, KEY_DAY_CURSOR, epochSecond.toString())

    /** The end of the newest night written, in epoch seconds. */
    fun sleepCursor(deviceId: String): Long? = state.get(deviceId, KEY_SLEEP_CURSOR)?.toLongOrNull()

    fun putSleepCursor(deviceId: String, epochSecond: Long) = state.put(deviceId, KEY_SLEEP_CURSOR, epochSecond.toString())

    /** The newest change of a dictionary series taken, in milliseconds since 1970. */
    fun dictionaryCursor(deviceId: String, dictionaryClass: Int): Long? = state.get(deviceId, KEY_DICTIONARY_CURSOR + dictionaryClass)?.toLongOrNull()

    fun putDictionaryCursor(deviceId: String, dictionaryClass: Int, millis: Long) =
        state.put(deviceId, KEY_DICTIONARY_CURSOR + dictionaryClass, millis.toString())

    /** The start of the newest workout written, in epoch seconds. */
    fun workoutCursor(deviceId: String): Long? = state.get(deviceId, KEY_WORKOUT_CURSOR)?.toLongOrNull()

    fun putWorkoutCursor(deviceId: String, epochSecond: Long) = state.put(deviceId, KEY_WORKOUT_CURSOR, epochSecond.toString())

    /**
     * The starts, in epoch seconds, of the workouts the band showed for another app
     * ([HuaweiLinkedWorkoutRunner]), newest last: the band keeps each as one of its own, which a
     * sync leaves out, since that app records it ([isLinkedWorkout]). The last [LINKED_KEPT].
     */
    fun linkedWorkouts(deviceId: String): List<Long> =
        state.get(deviceId, KEY_LINKED_WORKOUTS)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()

    fun putLinkedWorkout(deviceId: String, startEpochSecond: Long) {
        val kept = (linkedWorkouts(deviceId) - startEpochSecond + startEpochSecond).takeLast(LINKED_KEPT)
        state.put(deviceId, KEY_LINKED_WORKOUTS, kept.joinToString(","))
    }

    /** Whether a band workout that began at [startEpochSecond] is one it showed for another app: its start within a minute of one kept. */
    fun isLinkedWorkout(deviceId: String, startEpochSecond: Long): Boolean =
        linkedWorkouts(deviceId).any { kotlin.math.abs(it - startEpochSecond) <= LINKED_SLACK_SECONDS }

    /**
     * The starts, in epoch seconds, of the band's workouts written with all it had of them, in the
     * order written: a band lists a workout again for as long as it ended within the range asked,
     * and one of these is not read again. The last [WRITTEN_KEPT].
     */
    fun writtenWorkouts(deviceId: String): List<Long> =
        state.get(deviceId, KEY_WRITTEN_WORKOUTS)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()

    fun putWrittenWorkouts(deviceId: String, startEpochSeconds: List<Long>) {
        val kept = (writtenWorkouts(deviceId) - startEpochSeconds.toSet() + startEpochSeconds).takeLast(WRITTEN_KEPT)
        state.put(deviceId, KEY_WRITTEN_WORKOUTS, kept.joinToString(","))
    }

    /** Whether the phone's notifications go to the band: so, unless switched off for it. */
    fun showsNotifications(deviceId: String): Boolean = state.get(deviceId, KEY_NOTIFICATIONS) != OFF

    fun putShowsNotifications(deviceId: String, on: Boolean) = state.put(deviceId, KEY_NOTIFICATIONS, OFF.takeIf { !on })

    /** The band's settings as the wearer chose them on the phone. */
    fun choices(deviceId: String): HuaweiChoices = HuaweiChoices.decode(state.get(deviceId, KEY_CHOICES))

    /** Keeps [choices], to be sent at the band's next link unless [sent]. */
    fun putChoices(deviceId: String, choices: HuaweiChoices, sent: Boolean) {
        state.put(deviceId, KEY_CHOICES, choices.encode())
        putChoicesSent(deviceId, sent)
    }

    /** Whether the band has the phone's choices; a band just paired has not. */
    fun choicesSent(deviceId: String): Boolean = state.get(deviceId, KEY_CHOICES_SENT) == "1"

    fun putChoicesSent(deviceId: String, sent: Boolean) = state.put(deviceId, KEY_CHOICES_SENT, "1".takeIf { sent })

    /** What the band's stress measuring was last started from, or could be: the phone's calibration, or the band's newest reading since. */
    fun stressCalibration(deviceId: String): HuaweiStressCalibration? = HuaweiStressCalibration.decode(state.get(deviceId, KEY_STRESS_CALIBRATION))

    fun putStressCalibration(deviceId: String, calibration: HuaweiStressCalibration) = state.put(deviceId, KEY_STRESS_CALIBRATION, calibration.encode())

    /**
     * Whether the band was last switched on with the stress switch alone ([HuaweiStress.switchOn]) and took it:
     * with no calibration kept, it needs none, and a later answer of another code means it was on already;
     * with one kept, the switch alone took the calibration's place, and the calibration goes again.
     */
    fun stressSwitchAlone(deviceId: String): Boolean = state.get(deviceId, KEY_STRESS_SWITCH_ALONE) == "1"

    fun putStressSwitchAlone(deviceId: String, alone: Boolean = true) = state.put(deviceId, KEY_STRESS_SWITCH_ALONE, "1".takeIf { alone })

    /** The quick replies the wearer set for the band, one an entry; null before they set any. */
    fun quickReplies(deviceId: String): List<String>? =
        state.get(deviceId, KEY_QUICK_REPLIES)?.let { kept -> kept.split('\n').filter(String::isNotEmpty) }

    /** Kept one a line, as a reply is a single line ([HuaweiQuickReplies.replies]); none brings the default ones back. */
    fun putQuickReplies(deviceId: String, replies: List<String>) =
        state.put(deviceId, KEY_QUICK_REPLIES, replies.joinToString("\n").takeIf(String::isNotEmpty))

    /** Whether the watch is sent the satellite data it asks for ([HuaweiEphemerisRelay]): off until the wearer switches it on. */
    fun sendsEphemeris(deviceId: String): Boolean = state.get(deviceId, KEY_EPHEMERIS) == "1"

    fun putSendsEphemeris(deviceId: String, on: Boolean) = state.put(deviceId, KEY_EPHEMERIS, "1".takeIf { on })

    /** What the watch last asked for: when (epoch milliseconds), and the kind and version where it said ("tag v3"). */
    fun ephemerisAsked(deviceId: String): Pair<Long, String?>? =
        state.get(deviceId, KEY_EPHEMERIS_ASKED)?.split('|', limit = 2)?.let { parts -> parts[0].toLongOrNull()?.let { it to parts.getOrNull(1)?.takeIf(String::isNotEmpty) } }

    fun putEphemerisAsked(deviceId: String, atMillis: Long, wanted: String?) =
        state.put(deviceId, KEY_EPHEMERIS_ASKED, "$atMillis|${wanted.orEmpty()}")

    /** Whether another app's workout shows on the band as it records: off until the wearer switches it on. */
    fun showsPhoneWorkout(deviceId: String): Boolean = state.get(deviceId, KEY_PHONE_WORKOUT) == "1"

    fun putShowsPhoneWorkout(deviceId: String, on: Boolean) = state.put(deviceId, KEY_PHONE_WORKOUT, "1".takeIf { on })

    /** Whether the phone's calendar goes to the band: off until the wearer switches it on. */
    fun calendar(deviceId: String): Boolean = state.get(deviceId, KEY_CALENDAR) == "1"

    fun putCalendar(deviceId: String, on: Boolean) = state.put(deviceId, KEY_CALENDAR, "1".takeIf { on })

    /** Whether the band works in China's datum ([HuaweiGpsSupport.mars]), as it answered once; null before it was asked. */
    fun chinaDatum(deviceId: String): Boolean? = state.get(deviceId, KEY_CHINA_DATUM)?.let { it == "1" }

    fun putChinaDatum(deviceId: String, china: Boolean) = state.put(deviceId, KEY_CHINA_DATUM, if (china) "1" else "0")

    /** Whether the band's workouts get the phone's GPS: off until the wearer switches it on. */
    fun phoneGps(deviceId: String): Boolean = state.get(deviceId, KEY_PHONE_GPS) == "1"

    fun putPhoneGps(deviceId: String, on: Boolean) = state.put(deviceId, KEY_PHONE_GPS, "1".takeIf { on })

    /** Whether the band is told the phone is a Huawei phone ([HuaweiPhoneAnswers.phoneInfo]): an experiment, off until the wearer switches it on. */
    fun asHuaweiPhone(deviceId: String): Boolean = state.get(deviceId, KEY_AS_HUAWEI_PHONE) == "1"

    fun putAsHuaweiPhone(deviceId: String, on: Boolean) = state.put(deviceId, KEY_AS_HUAWEI_PHONE, "1".takeIf { on })

    private companion object {
        const val KEY_PHONE_GPS = "huawei.phone_gps"
        const val KEY_CHINA_DATUM = "huawei.china_datum"
        const val KEY_AS_HUAWEI_PHONE = "huawei.as_huawei_phone"
        const val KEY_CALENDAR = "huawei.calendar"
        const val KEY_PHONE_WORKOUT = "huawei.phone_workout"
        const val KEY_EPHEMERIS = "huawei.ephemeris"
        const val KEY_EPHEMERIS_ASKED = "huawei.ephemeris_asked"
        const val KEY_QUICK_REPLIES = "huawei.quick_replies"
        const val KEY_STRESS_CALIBRATION = "huawei.stress_calibration"
        const val KEY_STRESS_SWITCH_ALONE = "huawei.stress_switch_alone"
        const val KEY_CHOICES = "huawei.choices"
        const val KEY_CHOICES_SENT = "huawei.choices_sent"
        const val KEY_NOTIFICATIONS = "huawei.notifications"
        const val OFF = "0"
        const val KEY_WORKOUT_CURSOR = "huawei.cursor.workout"
        const val KEY_LINKED_WORKOUTS = "huawei.linked_workouts"
        const val LINKED_KEPT = 20
        const val KEY_WRITTEN_WORKOUTS = "huawei.written_workouts"
        const val WRITTEN_KEPT = 20
        const val LINKED_SLACK_SECONDS = 60L
        const val KEY_DICTIONARY_CURSOR = "huawei.cursor.dictionary."
        const val KEY_SLEEP_CURSOR = "huawei.cursor.sleep"
        const val KEY_DAY_CURSOR = "huawei.cursor.day"
        const val KEY_IDENTITY = "huawei.identity"
        const val KEY_AUTH = "huawei.key"
        const val KEY_ACCOUNT = "huawei.account"
        const val KEY_REFUSED = "huawei.refused"
        const val KEY_KEY_REFUSALS = "huawei.key_refusals"
        const val KEY_TRANSPORT = "huawei.transport"
        const val KEY_MODEL = "huawei.model"
        const val KEY_SOFTWARE = "huawei.software"
        const val KEY_NAME = "huawei.name"
        const val KEY_CAPABILITIES = "huawei.capabilities"
        const val KEY_FORCED = "huawei.forced_settings"
        const val KEY_CAPABILITIES_SOFTWARE = "huawei.capabilities_software"
        const val KEY_CHARGING = "huawei.charging"
        const val TRANSPORT_BR = "br"
        const val TRANSPORT_LE = "le"
    }
}

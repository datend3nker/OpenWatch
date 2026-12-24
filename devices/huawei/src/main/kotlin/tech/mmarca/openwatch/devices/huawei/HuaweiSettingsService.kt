package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import android.text.format.DateFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.openwatch.data.repository.contract.BodyProfileRepository
import tech.mmarca.openwatch.data.repository.contract.HuaweiPhonePreferences
import tech.mmarca.openwatch.devices.core.DailyGoal
import tech.mmarca.openwatch.devices.core.SharedGoals
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** How the phone writes dates and times, and its language: what the band is told to follow. */
data class HuaweiPhoneFormats(val languageTag: String, val hours24: Boolean, val dateOrder: HuaweiDateOrder)

/**
 * A band's settings. What follows the app (the wearer's body from the body profile, the step
 * goal the connected apps share, the units, and the phone's language and date and time formats)
 * is sent on every held link. The wearer's choices for the band ([HuaweiChoices]) are sent when
 * chosen, and once after pairing; the band's stress measuring among them, switched on alone where
 * the band takes it, as Huawei Health does at each link, else from the calibration kept for it
 * ([HuaweiStressCalibrator]).
 */
@Singleton
class HuaweiSettingsService internal constructor(
    private val store: HuaweiStore,
    private val held: HuaweiHeldLinks,
    private val bodyProfile: BodyProfileRepository,
    private val goals: SharedGoals,
    private val preferences: HuaweiPhonePreferences,
    private val formats: () -> HuaweiPhoneFormats,
    private val today: () -> LocalDate,
) : HuaweiBandListener {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        store: HuaweiStore,
        held: HuaweiHeldLinks,
        bodyProfile: BodyProfileRepository,
        goals: SharedGoals,
        preferences: HuaweiPhonePreferences,
    ) : this(store, held, bodyProfile, goals, preferences, { phoneFormats(context) }, LocalDate::now)

    private val log = HuaweiLog

    override fun handles(packet: HuaweiPacket): Boolean = false

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) = Unit

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        val capabilities = store.capabilities(device.id)
        send(link, capabilities, followed(capabilities), "profile, goal and formats")
        val choices = store.choices(device.id)
        if (!store.choicesSent(device.id)) {
            send(link, capabilities, choices.settings(), "choices not sent before")
            sendStress(link, capabilities, device.id, choices.autoStress)
            store.putChoicesSent(device.id, true)
        } else if (choices.autoStress == true && HuaweiStress.available(capabilities)) {
            keepStressOn(link, capabilities, device.id)
        }
    }

    /**
     * At each link, a band whose stress measuring is on: one with no calibration kept is sent the
     * switch alone again, as Huawei Health does with a band that needs none (a Band 11); a
     * calibrated one is left as it is. The switch alone took the place
     * of a Band 9's and a GT 4's calibration, which asked for Huawei Health again: one that was
     * sent it since its calibration is sent the calibration once more, and no longer the switch.
     */
    private suspend fun keepStressOn(link: HuaweiLink, capabilities: HuaweiCapabilities, deviceId: String) {
        val calibration = store.stressCalibration(deviceId)
        when {
            calibration == null -> stressOn(link, capabilities, deviceId)
            store.stressSwitchAlone(deviceId) -> {
                send(link, capabilities, listOf(HuaweiStress.on(calibration)), "stress on, its calibration again in place of the switch alone")
                store.putStressSwitchAlone(deviceId, false)
            }
        }
    }

    /**
     * Switches the band's stress measuring on now, with the switch alone where the band takes it,
     * else from the calibration kept; keeps the choice when it went. [HuaweiStressSwitch.NEEDS_CALIBRATION]:
     * the band wants a first measurement, and none is kept.
     */
    suspend fun switchStressOn(deviceId: String): HuaweiStressSwitch {
        val choices = store.choices(deviceId).copy(autoStress = true)
        val link = held.grantedLink(deviceId) ?: return HuaweiStressSwitch.NOT_REACHED.also {
            store.putChoices(deviceId, choices, sent = false)
            log.log("stress: on, sent at the band's next link")
        }
        if (!stressOn(link, store.capabilities(deviceId), deviceId)) return HuaweiStressSwitch.NEEDS_CALIBRATION
        store.putChoices(deviceId, choices, sent = store.choicesSent(deviceId))
        return HuaweiStressSwitch.ON
    }

    /** Whether the band measures stress on its own: switched on alone, or once the phone has calibrated it. */
    fun takesStress(deviceId: String): Boolean = HuaweiStress.available(store.capabilities(deviceId))

    /** Whether a calibration is kept for the band: its stress measuring can be switched on without a new one. */
    fun stressCalibrated(deviceId: String): Boolean = store.stressCalibration(deviceId) != null

    /** Keeps [calibration] and switches the band's stress measuring on from it; false where no link is held, and it goes at the band's next link. */
    suspend fun saveStressCalibration(deviceId: String, calibration: HuaweiStressCalibration): Boolean {
        store.putStressCalibration(deviceId, calibration)
        return save(deviceId, store.choices(deviceId).copy(autoStress = true), stress = true)
    }

    /** Which of the wearer's choices the band takes. */
    /** The settings the band does not list that the wearer may have OpenWatch offer and send anyway ([HuaweiStore.forced]). */
    fun forcible(deviceId: String): Set<Int> {
        val listed = store.listedCapabilities(deviceId)
        return HuaweiBandSettings.FORCIBLE.filterNot { listed.supports(HuaweiBandSettings.FORCIBLE_SERVICE, it) }.toSet()
    }

    fun forced(deviceId: String): Set<Int> = store.forced(deviceId)

    /** Offers and sends [commandId] though the band does not list it, or no longer; logged by its command, as the band's abilities are. */
    fun setForced(deviceId: String, commandId: Int, on: Boolean) {
        store.putForced(deviceId, commandId, on)
        log.log("settings: ${"%02x".format(commandId)} ${if (on) "offered though the band does not list it" else "no longer offered"}")
    }

    fun takes(deviceId: String): Set<Int> {
        val capabilities = store.capabilities(deviceId)
        return HuaweiChoices().settings().filter { HuaweiBandSettings.supported(it, capabilities) }.map { it.commandId }.toSet()
    }

    /**
     * Keeps [choices] and sends them over the band's held link; false where no link is held,
     * and they go at the band's next link.
     */
    suspend fun save(deviceId: String, choices: HuaweiChoices): Boolean =
        save(deviceId, choices, stress = store.choices(deviceId).autoStress != choices.autoStress || !store.choicesSent(deviceId))

    /** [stress]: whether the stress choice goes too. It carries the calibration, so it goes only when it changed, not with every other choice. */
    private suspend fun save(deviceId: String, choices: HuaweiChoices, stress: Boolean): Boolean {
        store.putChoices(deviceId, choices, sent = false)
        val link = held.grantedLink(deviceId) ?: return false.also { log.log("choices kept, sent at the band's next link") }
        val capabilities = store.capabilities(deviceId)
        send(link, capabilities, choices.settings(), "choices")
        if (stress) sendStress(link, capabilities, deviceId, choices.autoStress)
        store.putChoicesSent(deviceId, true)
        return true
    }

    /**
     * Switches the band's stress measuring as the wearer chose ([stressOn], or off), or nothing
     * where they never chose. A band that reads the mood is switched off over DataSync alone.
     */
    private suspend fun sendStress(link: HuaweiLink, capabilities: HuaweiCapabilities, deviceId: String, on: Boolean?) {
        if (on == null || !HuaweiStress.available(capabilities)) return
        if (on) {
            stressOn(link, capabilities, deviceId)
            return
        }
        val emotions = HuaweiStress.switchesEmotions(capabilities)
        if (emotions) link.send(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiStress.emotions(false))
        log.log("stress: switched off${if (emotions) ", mood with it" else ""}")
        if (!emotions) send(link, capabilities, listOf(HuaweiStress.off()), "stress off")
    }

    /**
     * Stress measuring on: from the calibration kept, which a band
     * that needs one measures from; with none kept, the switch alone, as Huawei Health switches a
     * band that needs no first measurement. A calibrated band is never sent the switch alone: an
     * older one takes it (100000) and drops its calibration, and asks for Huawei Health again. A
     * band that reads the mood has that switched on with it. True when the band measures from now
     * on; false when it wants a calibration and none is kept.
     */
    private suspend fun stressOn(link: HuaweiLink, capabilities: HuaweiCapabilities, deviceId: String): Boolean {
        if (HuaweiStress.switchesEmotions(capabilities)) link.send(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiStress.emotions(true))
        val calibration = store.stressCalibration(deviceId)
        if (calibration != null) {
            send(link, capabilities, listOf(HuaweiStress.on(calibration)), "stress on, calibrated")
            store.putStressSwitchAlone(deviceId, false)
            return true
        }
        val switch = HuaweiStress.switchOn()
        val code = try {
            link.request(switch.serviceId, switch.commandId, switch.body, timeout = WAIT).tlv().int(RESULT)
        } catch (_: HuaweiTimeoutException) {
            null
        }
        when {
            code == DONE -> {
                store.putStressSwitchAlone(deviceId)
                log.log("stress: on, by the switch alone")
                return true
            }
            // A band that took it before answers another code once it is on already.
            store.stressSwitchAlone(deviceId) -> {
                log.log("stress: on already (code $code)")
                return true
            }
        }
        log.log("stress: the band wants a calibration first (code $code)")
        return false
    }

    /** The Huawei ID named for the band; null for none. */
    fun account(deviceId: String): String? = store.account(deviceId)

    /**
     * Keeps [account] as the band's Huawei ID, or none for null. A band is told its account as a
     * session begins ([HuaweiBandSetup]), so a held link is let go and the next one, dialled at
     * once, tells it; false where no link is held, and the band hears at its next one. A band
     * told another account than it holds asks its wearer before it switches.
     */
    fun saveAccount(deviceId: String, account: String?): Boolean {
        store.putAccount(deviceId, account)
        val link = held.linkFor(deviceId) ?: return false.also { log.log("account ${if (account == null) "cleared" else "kept"}, told at the band's next link") }
        log.log("account ${if (account == null) "cleared" else "kept"}, the held link let go to tell the band")
        held.retire(deviceId, link)
        return true
    }

    /** The settings that follow the app, as the band takes them now. */
    internal fun followed(capabilities: HuaweiCapabilities): List<HuaweiSetting> = buildList {
        val profile = bodyProfile.declared()
        val body = HuaweiBody(
            heightCm = profile.heightCm?.roundToInt(),
            weightKg = profile.weightKg,
            birthDate = null,
            age = profile.ageYears(today()),
            female = profile.sex?.let { it == BiologicalSex.FEMALE },
        )
        add(HuaweiBandSettings.userInfo(body, capabilities))
        goals.current()[DailyGoal.STEPS]?.let { add(HuaweiBandSettings.stepGoal(it)) }
        val phone = formats()
        add(HuaweiBandSettings.language(phone.languageTag, preferences.imperialUnits))
        add(HuaweiBandSettings.dateFormat(phone.dateOrder, phone.hours24))
    }

    /** Sends what of [settings] the band takes, and logs how many of [what] went and were answered. */
    private suspend fun send(link: HuaweiLink, capabilities: HuaweiCapabilities, settings: List<HuaweiSetting>, what: String) {
        val taken = settings.filter { HuaweiBandSettings.supported(it, capabilities) }
        var answered = 0
        for (setting in taken) {
            try {
                link.request(setting.serviceId, setting.commandId, setting.body, timeout = WAIT)
                answered++
            } catch (_: HuaweiTimeoutException) {
                log.log("setting %02x/%02x not answered".format(setting.serviceId, setting.commandId))
            }
        }
        log.log("settings ($what): ${taken.size} of ${settings.size} taken by the band, $answered answered")
    }

    private companion object {
        val WAIT = 2.seconds

        /** The tag of a band's answer code, and the code of "done". */
        const val RESULT = 0x7F
        const val DONE = 100_000

        fun phoneFormats(context: Context): HuaweiPhoneFormats {
            val locale = Locale.getDefault()
            val country = locale.country.ifEmpty { locale.language }
            val order = when (runCatching { DateFormat.getDateFormatOrder(context).firstOrNull() }.getOrNull()) {
                'y' -> HuaweiDateOrder.YEAR_FIRST
                'M' -> HuaweiDateOrder.MONTH_FIRST
                else -> HuaweiDateOrder.DAY_FIRST
            }
            return HuaweiPhoneFormats("${locale.language}-${country.uppercase(Locale.ROOT)}", DateFormat.is24HourFormat(context), order)
        }
    }
}

/** How switching a band's stress measuring on went ([HuaweiSettingsService.switchStressOn]). */
enum class HuaweiStressSwitch {
    /** The band measures from now on. */
    ON,

    /** The band wants a first measurement from the phone, and none is kept. */
    NEEDS_CALIBRATION,

    /** No link is held: the choice is kept, and goes at the band's next link. */
    NOT_REACHED,
}

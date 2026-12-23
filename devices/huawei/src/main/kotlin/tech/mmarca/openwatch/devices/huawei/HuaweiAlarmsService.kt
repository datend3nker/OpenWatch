package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * A band's alarms as the alarms screen edits them: its event alarms and smart alarm, whether it
 * lists them ([readable]; one that does not starts from none, and a save replaces them all),
 * and whether it has a smart alarm.
 */
data class HuaweiAlarmBook(
    val alarms: List<HuaweiAlarm>,
    val smart: HuaweiSmartAlarm?,
    val readable: Boolean,
    val hasSmart: Boolean,
    /** How many event alarms the band keeps ([HuaweiAlarms.slotsFor]). */
    val slots: Int = HuaweiAlarms.SLOTS,
)

/** Reads and replaces a band's alarms over its held link, or a link of its own. */
@Singleton
class HuaweiAlarmsService @Inject constructor(
    private val registry: DeviceRegistry,
    private val sessions: HuaweiSessions,
    private val store: HuaweiStore,
) {
    /** Whether the band said, at its last session, that it takes alarms. */
    fun available(deviceId: String): Boolean = store.capabilities(deviceId).supports(HuaweiAlarms.SERVICE, HuaweiAlarms.EVENT_ALARMS)

    suspend fun read(deviceId: String): HuaweiAlarmBook = withAlarms(deviceId) { alarms ->
        HuaweiAlarmBook(
            alarms = alarms.read(),
            smart = if (alarms.hasSmart) alarms.readSmart() else null,
            readable = alarms.canRead,
            hasSmart = alarms.hasSmart,
            slots = alarms.slots,
        )
    }

    /** Replaces the band's event alarms with [alarms], and its smart alarm with [smart] where given. */
    suspend fun write(deviceId: String, alarms: List<HuaweiAlarm>, smart: HuaweiSmartAlarm?) = withAlarms(deviceId) { band ->
        band.write(alarms)
        smart?.let { band.writeSmart(it) }
    }

    private suspend fun <T> withAlarms(deviceId: String, body: suspend (HuaweiAlarms) -> T): T {
        val device: BleSensorDevice = registry.devices.firstOrNull { it.id == deviceId } ?: throw HuaweiNotPairedException()
        val slots = HuaweiAlarms.slotsFor(store.bandInfo(deviceId)?.model, device.bluetoothName ?: device.displayName)
        return sessions.open(device, RadioLeaseOwner.SETTINGS) { link -> body(HuaweiAlarms(link, store.capabilities(deviceId), slots)) }
    }
}

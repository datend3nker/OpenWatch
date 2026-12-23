package tech.mmarca.openwatch.devices.huawei

import android.os.Build
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseBusyException
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.pairing.CompanionFilter
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.core.pairing.WatchPairingPort
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** The steps a band's pairing shows, in order. */
enum class HuaweiOnboardStep { BONDING, CONNECTING, PAIRING, READING, ASSOCIATING }

/** Why a band was not added. */
enum class HuaweiOnboardFailure {
    /** Android's pairing dialog was declined or failed. */
    BOND_REFUSED,

    /** The band did not answer: out of range, off, or held by another phone. */
    UNREACHABLE,

    /** The band refused to pair: it may want a reset, or the wearer declined on the band. */
    REFUSED,

    /** The band is busy with something else (an update), or another part of the app holds its radio. */
    BUSY,
}

sealed interface HuaweiOnboardOutcome {
    data class Succeeded(val device: BleSensorDevice, val associated: Boolean) : HuaweiOnboardOutcome

    data class Failed(val reason: HuaweiOnboardFailure) : HuaweiOnboardOutcome
}

/**
 * Turns a scanned band into a registered `(WATCH, HUAWEI)` device.
 *
 * A band whose bond lists its serial channel is reached over Bluetooth Classic, which needs the
 * Android bond (made here when missing); any other over its GATT service, with no bond. The
 * pairing is the band's own handshake under a name the phone makes up for the band and keeps;
 * the band hands over its PIN on the link, so the wearer types nothing. The session it opens is
 * used at once to ask the band what it is and can do and to set its clock. A band the vendor's
 * app tied to a Huawei ID keeps it when the wearer names it ([account]), kept then for every
 * later session; named none, such a band asks its wearer to switch. The companion
 * association comes last and is optional: it lets the app reach the band from the background,
 * and a band added without it still syncs while the app is open.
 */
@Singleton
class OnboardHuaweiWatchUseCase(
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val sessions: HuaweiSessions,
    private val radio: HuaweiRadio,
    private val pairing: WatchPairingPort,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
    private val phoneModel: String,
) {
    @Inject
    constructor(
        registry: DeviceRegistry,
        store: HuaweiStore,
        sessions: HuaweiSessions,
        radio: HuaweiRadio,
        pairing: WatchPairingPort,
    ) : this(registry, store, sessions, radio, pairing, Instant::now, ZoneId::systemDefault, Build.MODEL ?: "Android")

    private val log = HuaweiLog

    suspend operator fun invoke(
        device: BleDiscoveredDevice,
        displayName: String,
        kind: BleDeviceKind = BleDeviceKind.WATCH,
        account: String? = null,
        onStep: (HuaweiOnboardStep) -> Unit = {},
    ): HuaweiOnboardOutcome {
        // A band found by a Classic inquiry is reached over Classic too: it is bonded first, and its serial channel found then.
        val classic = HuaweiWatches.SERIAL_SERVICE in device.classicServiceUuids || device.foundOverClassic || radio.offersSerialChannel(device.address)
        // A band added again keeps the name the phone gave itself: the band knows the phone by it.
        val earlier = registry.devices.firstOrNull { it.address.equals(device.address, ignoreCase = true) && it.integration == HuaweiWatches.INTEGRATION }
        // And the Huawei ID kept for it, where none is named now: told none, a band tied to one asks
        // its wearer to switch account. Band settings is where it is cleared.
        val named = account ?: earlier?.let { store.account(it.id) }
        log.log(
            "pairing start over ${if (classic) "Classic" else "BLE"}: found over ${if (device.foundOverClassic) "Classic" else "BLE"}, " +
                "serial channel listed ${HuaweiWatches.SERIAL_SERVICE in device.classicServiceUuids}, " +
                "Huawei ID ${if (account != null) "given" else if (named != null) "kept" else "none"}, band ${if (earlier != null) "added before" else "new"}",
        )
        if (classic) {
            onStep(HuaweiOnboardStep.BONDING)
            val bond = pairing.bond(device.address)
            log.log("pairing: bond ${bond.name.lowercase(Locale.ROOT)}")
            when (bond) {
                WatchBondResult.ALREADY_BONDED, WatchBondResult.BONDED -> Unit
                WatchBondResult.REFUSED -> return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.BOND_REFUSED)
                WatchBondResult.UNREACHABLE -> return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE)
            }
        }
        val identity = earlier?.let { store.identity(it.id) } ?: HuaweiIdentity.create(SecureRandom(), phoneModel)
        onStep(HuaweiOnboardStep.CONNECTING)
        val paired = try {
            sessions.pair(
                device.address,
                classic,
                identity,
                RadioLeaseOwner.SYNC,
                onStep = { step ->
                    log.log("pairing: handshake ${step.name.lowercase(Locale.ROOT)}")
                    when (step) {
                        HuaweiHandshakeStep.GREETING -> Unit
                        HuaweiHandshakeStep.PAIRING, HuaweiHandshakeStep.OPENING -> onStep(HuaweiOnboardStep.PAIRING)
                    }
                },
            ) { link, start ->
                onStep(HuaweiOnboardStep.READING)
                val config = HuaweiDeviceConfig(link)
                val info = config.bandInfo()
                log.log("pairing: band ${info.model}${info.name?.let { " ($it)" }.orEmpty()}, software ${info.softwareVersion}")
                val now = now()
                config.setClock(now.epochSecond, zone().rules.getOffset(now))
                val battery = config.battery()
                val capabilities = config.capabilities()
                log.log("pairing: capabilities ${capabilities.summary()}")
                // Off its first-run screen: a band not told it is set up measures nothing.
                HuaweiBandSetup(link, capabilities, log::log).complete(device.name ?: displayName, now.toEpochMilli(), named)
                Paired(start.authKey, info, capabilities, battery)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: RadioLeaseBusyException) {
            log.log("pairing: the radio is busy with another part of the app")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.BUSY)
        } catch (_: HuaweiBandBusyException) {
            log.log("pairing: the band is busy")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.BUSY)
        } catch (error: HuaweiUnreachableException) {
            log.log("pairing: band out of reach")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE)
        } catch (error: HuaweiLinkLostException) {
            log.log("pairing: link dropped")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE)
        } catch (error: HuaweiTimeoutException) {
            log.log("pairing: the band went silent")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE)
        } catch (error: HuaweiProtocolException) {
            log.log("pairing refused: ${error::class.simpleName}")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.REFUSED)
        } catch (error: Exception) {
            // Whatever else the platform throws is a pairing that did not finish, with its lines to
            // send: the add sheet's scope catches nothing, so it would end the app.
            log.log("pairing failed: ${error::class.simpleName}")
            return HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE)
        }
        val row = registry.addDevice(
            displayName = displayName,
            address = device.address,
            bluetoothName = device.name,
            capabilities = emptySet(),
            kind = kind,
            integration = HuaweiWatches.INTEGRATION,
        )
        store.putIdentity(row.id, identity)
        store.putKey(row.id, paired.key)
        store.putAccount(row.id, named)
        store.putClassic(row.id, classic)
        store.putBandInfo(row.id, paired.info)
        store.putCapabilities(row.id, paired.capabilities, paired.info.softwareVersion)
        paired.battery.percent?.let { registry.updateBatteryLevel(row.id, it) }
        store.putCharging(row.id, paired.battery.charging)
        onStep(HuaweiOnboardStep.ASSOCIATING)
        val associated = try {
            pairing.associateCompanion(device.address, displayName, if (classic) CompanionFilter.BLE_OR_CLASSIC else CompanionFilter.BLE)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
        log.log("paired over ${if (classic) "Classic" else "BLE"}, associated: $associated")
        return HuaweiOnboardOutcome.Succeeded(row, associated)
    }

    /**
     * Pairs [device] again in place: a band added here that no longer takes its key, as after it
     * was paired with another app or reset. Its row stays, and with it what is kept for it (its
     * settings, its Huawei ID, its stress calibration, where each sync stopped, its history);
     * only the key is new. No scan: it is reached as it was.
     */
    suspend fun again(device: BleSensorDevice, onStep: (HuaweiOnboardStep) -> Unit = {}): HuaweiOnboardOutcome = invoke(
        BleDiscoveredDevice(
            address = device.address,
            name = device.bluetoothName,
            rssi = null,
            suggestedCapabilities = emptySet(),
            foundOverClassic = store.isClassic(device.id),
        ),
        displayName = device.displayName,
        kind = device.kind,
        onStep = onStep,
    )

    private class Paired(val key: ByteArray, val info: HuaweiBandInfo, val capabilities: HuaweiCapabilities, val battery: HuaweiBattery)
}

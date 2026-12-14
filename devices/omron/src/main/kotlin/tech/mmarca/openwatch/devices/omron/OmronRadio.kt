package tech.mmarca.openwatch.devices.omron

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openwatch.devices.core.DeviceLog
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.devices.core.ble.GattLink
import tech.mmarca.openwatch.devices.core.ble.GattLinkException
import tech.mmarca.openwatch.devices.core.withRadioLease

/** How the family opens a session's link: under the radio lease, for the length of [body]. A port, so the family is tested without a radio. */
interface OmronRadio {

    /**
     * Dials [address] holding its radio lease as [owner], makes the link ready for a session
     * (what [OmronTransport] asks of whoever opens it), runs [body] on it, and closes it
     * however [body] ends.
     *
     * The link is left as it comes up: no bond is asked for. A monitor takes its pairing on a
     * plain link and refuses it on one the phone secured (seen on an X2+ Connect, with a bond
     * made beforehand and with one made on the link).
     */
    suspend fun <T> withTransport(address: String, owner: String, body: suspend (OmronTransport) -> T): T
}

/** [OmronRadio] over the shared [GattLink]. */
@Singleton
class GattOmronRadio @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val leases: RadioLeaseRegistry,
) : OmronRadio {

    private val log = DeviceLog("Omron")

    override suspend fun <T> withTransport(address: String, owner: String, body: suspend (OmronTransport) -> T): T =
        leases.withRadioLease(address, owner) {
            // Unbounded: the binder thread must never wait on the session, and one brings a few dozen frames.
            val control = Channel<ByteArray>(Channel.UNLIMITED)
            val data = Channel<ByteArray>(Channel.UNLIMITED)
            val gatt = GattLink(
                context = context,
                address = address,
                log = log::log,
                onNotification = { characteristic, value ->
                    when (characteristic.uuid) {
                        CONTROL -> control.trySend(value.copyOf())
                        DATA_NOTIFY -> data.trySend(value.copyOf())
                    }
                },
            )
            try {
                // A monitor is not bonded, and its address is a random one, which Android must be told.
                gatt.dial(gatt.peripheral(randomAddress = true))
                // A handshake frame is 89 bytes and comes as one notification.
                val mtu = gatt.requestMtu(DESIRED_MTU)
                if (mtu < MIN_MTU) throw GattLinkException("the link is too narrow for a session")
                val services = gatt.discoverServices()
                val service = services.firstOrNull { it.uuid == SERVICE } ?: throw GattLinkException("not an Omron monitor")
                val link = Link(gatt, service, control, data, log)
                // As the vendor's app opens a session: the revisions read, the three channels on, a pause.
                services.firstOrNull { it.uuid == DEVICE_INFORMATION }?.let { information ->
                    for (revision in REVISIONS) information.getCharacteristic(revision)?.let { gatt.read(it) }
                }
                for (channel in listOf(CONTROL, DATA_NOTIFY, NOTICE)) gatt.subscribe(link.require(channel))
                delay(SETTLE_MILLIS)
                coroutineScope {
                    val dropped = launch {
                        gatt.onDisconnected.first()
                        val gone = GattLinkException("link dropped")
                        control.close(gone)
                        data.close(gone)
                    }
                    try {
                        body(link)
                    } finally {
                        dropped.cancel()
                    }
                }
            } finally {
                gatt.close()
                control.close()
                data.close()
            }
        }

    private class Link(
        private val gatt: GattLink,
        private val service: BluetoothGattService,
        private val control: Channel<ByteArray>,
        private val data: Channel<ByteArray>,
        private val log: DeviceLog,
    ) : OmronTransport {

        // Android writes a characteristic that also takes commands without a response unless told.
        private val controlWrite = require(CONTROL).apply { writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT }
        private val dataWrite = require(DATA_WRITE).apply { writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE }

        fun require(uuid: UUID): BluetoothGattCharacteristic =
            service.getCharacteristic(uuid) ?: throw GattLinkException("the monitor has no such characteristic")

        // The steps of a session, by the kind and size of each frame: a handshake frame's first two
        // bytes name its step, and a data frame is sealed, so nothing a reading holds is logged.
        override suspend fun control(frame: ByteArray, accept: (ByteArray) -> Boolean): ByteArray {
            gatt.write(controlWrite, frame)
            val answer = withTimeoutOrNull(REPLY_MILLIS) { awaited(control, accept) }
            log.log("control ${kind(frame)} (${frame.size}) -> ${answer?.let { "${kind(it)} (${it.size})" } ?: "no answer"}")
            return answer ?: throw GattLinkException("the monitor did not answer")
        }

        override suspend fun data(frame: ByteArray, accept: (ByteArray) -> Boolean): Boolean {
            gatt.write(dataWrite, frame)
            val answered = withTimeoutOrNull(REPLY_MILLIS) { awaited(data, accept) } != null
            log.log("data (${frame.size}) -> ${if (answered) "answered" else "no answer"}")
            return answered
        }

        /** A handshake frame's first two bytes, which name its step; a sealed frame is only that. */
        private fun kind(frame: ByteArray): String =
            if (frame.firstOrNull() == OmronSecureSession.DATA) "sealed" else frame.copyOf(minOf(2, frame.size)).toHexString()

        /** The first value of [channel] that [accept] takes; it fails when the link drops. */
        private suspend fun awaited(channel: Channel<ByteArray>, accept: (ByteArray) -> Boolean): ByteArray {
            for (value in channel) if (accept(value)) return value
            throw GattLinkException("link dropped")
        }
    }

    private companion object {
        val SERVICE: UUID = UUID.fromString(OmronGatt.SERVICE)
        val CONTROL: UUID = UUID.fromString(OmronGatt.CONTROL)
        val DATA_WRITE: UUID = UUID.fromString(OmronGatt.DATA_WRITE)
        val DATA_NOTIFY: UUID = UUID.fromString(OmronGatt.DATA_NOTIFY)
        val NOTICE: UUID = UUID.fromString(OmronGatt.NOTICE)
        val DEVICE_INFORMATION: UUID = UUID.fromString(OmronGatt.DEVICE_INFORMATION)
        val REVISIONS = listOf(OmronGatt.FIRMWARE_REVISION, OmronGatt.SOFTWARE_REVISION).map(UUID::fromString)

        const val DESIRED_MTU = 247

        /** The widest frame, the 89-byte pairing answer, and the three bytes a notification costs. */
        const val MIN_MTU = 92
        const val SETTLE_MILLIS = 750L
        const val REPLY_MILLIS = 5_000L
    }
}

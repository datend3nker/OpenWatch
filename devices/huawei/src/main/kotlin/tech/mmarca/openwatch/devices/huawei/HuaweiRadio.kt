package tech.mmarca.openwatch.devices.huawei

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.devices.core.ble.GattLink
import tech.mmarca.openwatch.devices.core.ble.GattLinkException
import tech.mmarca.openwatch.devices.core.withRadioLease

/** The band could not be reached: out of range, off, or its radio busy with another phone. */
class HuaweiUnreachableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** How the family opens a link to a band: under the radio lease, for the length of [withTransport]'s body. A port, so the family is tested without a radio. */
interface HuaweiRadio {

    /** Whether the band at [address] is bonded and offers its serial channel, so is reached over Bluetooth Classic. */
    fun offersSerialChannel(address: String): Boolean

    /**
     * Dials [address] holding its radio lease as [owner], over Bluetooth Classic's serial
     * channel when [classic] or the band's GATT service otherwise, runs [body] on the link and
     * closes it however [body] ends. A band out of reach throws [HuaweiUnreachableException].
     */
    suspend fun <T> withTransport(address: String, classic: Boolean, owner: String, body: suspend (HuaweiTransport) -> T): T

    /**
     * As [withTransport], for a link held open with no end of its own: the lease is taken only
     * when it is free (null at once otherwise), and given up, ending [body], as soon as another
     * part of the app asks for the radio. Null too when [body] was ended so.
     */
    suspend fun <T> withHeldTransport(address: String, classic: Boolean, owner: String, body: suspend (HuaweiTransport) -> T): T?
}

/**
 * Runs [connect], which blocks and heeds no cancel, on [io] and waits for it at most [millis].
 * [close] is what ends it, and is called however it fails. A connect that fails, or does not end
 * in time, is a band out of reach ([HuaweiUnreachableException]).
 *
 * The failure is caught where the connect runs. Thrown out of the child coroutine, it would fail
 * this scope with the socket's own exception whatever the waiter threw in its place, and a band
 * out of reach would reach a sync as an unknown error and a pairing as one nothing catches.
 */
internal suspend fun connectWithin(io: CoroutineDispatcher, millis: Long, connect: () -> Unit, close: () -> Unit): Unit = coroutineScope {
    val connecting = async(io) { runCatching(connect) }
    val outcome = try {
        withTimeout(millis) { connecting.await() }
    } catch (error: CancellationException) {
        runCatching(close)
        throw if (error is TimeoutCancellationException) HuaweiUnreachableException("the band did not answer") else error
    }
    outcome.onFailure { error ->
        runCatching(close)
        throw if (error is IOException) HuaweiUnreachableException("the serial channel did not open", error) else error
    }
}

/** [HuaweiRadio] over the platform's Bluetooth: a secure RFCOMM socket, or the shared [GattLink]. */
@Singleton
class AndroidHuaweiRadio @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val leases: RadioLeaseRegistry,
    private val dispatchers: DispatcherProvider,
) : HuaweiRadio {

    private val log = HuaweiLog

    @SuppressLint("MissingPermission")
    override fun offersSerialChannel(address: String): Boolean = runCatching {
        val device = adapterDevice(address)
        device.bondState == BluetoothDevice.BOND_BONDED &&
            device.uuids.orEmpty().any { it.uuid == SERIAL }
    }.getOrDefault(false)

    override suspend fun <T> withTransport(address: String, classic: Boolean, owner: String, body: suspend (HuaweiTransport) -> T): T =
        leases.withRadioLease(address, owner) {
            if (classic) overSerialChannel(address, body) else overGatt(address, body)
        }

    override suspend fun <T> withHeldTransport(address: String, classic: Boolean, owner: String, body: suspend (HuaweiTransport) -> T): T? {
        if (!leases.acquire(address, owner, HELD_TTL_MILLIS)) return null
        var yielded = false
        try {
            return coroutineScope {
                val work = async { if (classic) overSerialChannel(address, body) else overGatt(address, body) }
                val renewals = launch {
                    while (true) {
                        delay(HELD_RENEW_MILLIS)
                        // A held link yields to whatever asks for the radio: it has no end to wait for.
                        if (!leases.renew(address, owner, HELD_TTL_MILLIS, yieldToWaiter = true)) {
                            // A renew fails for a real asker — yield the radio — or because our own lease lapsed
                            // under a starved timer: the CPU slept with no band traffic while the lease clock
                            // (elapsedRealtime) kept counting past the TTL. Reclaim a still-free lease and keep
                            // the link up; only a real waiter, or another owner that took the free lease, ends it.
                            if (leases.waiter(address) == null && leases.acquire(address, owner, HELD_TTL_MILLIS)) {
                                // A distinct line, so a capture proves this build reclaims and tells a lapse apart.
                                log.log("held link kept: its lapsed lease was free and reclaimed")
                                continue
                            }
                            yielded = true
                            // Who holds or waits for the radio now, so a capture names the task, not just "another".
                            log.log("held link yielded the radio to ${leases.owner(address) ?: leases.waiter(address) ?: "another task"}")
                            work.cancel()
                            break
                        }
                    }
                }
                try {
                    work.await()
                } catch (cancelled: CancellationException) {
                    if (yielded) null else throw cancelled
                } finally {
                    renewals.cancel()
                }
            }
        } finally {
            leases.release(address, owner)
        }
    }

    @SuppressLint("MissingPermission")
    private fun adapterDevice(address: String): BluetoothDevice {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) throw HuaweiUnreachableException("Bluetooth is off")
        return adapter.getRemoteDevice(address)
    }

    /**
     * A secure RFCOMM socket to the band's serial channel, found by its service record, so it
     * needs the Android bond. A socket's connect and read block and do not heed a coroutine's
     * cancel; closing the socket ends both, so that is how they are stopped.
     */
    @SuppressLint("MissingPermission")
    private suspend fun <T> overSerialChannel(address: String, body: suspend (HuaweiTransport) -> T): T {
        val socket = withContext(dispatchers.io) { adapterDevice(address).createRfcommSocketToServiceRecord(SERIAL) }
        try {
            connect(socket)
            log.log("serial channel open")
            val transport = SerialTransport(socket)
            return coroutineScope {
                val reader = launch(dispatchers.io) { transport.readUntilClosed() }
                try {
                    body(transport)
                } finally {
                    reader.cancel()
                    runCatching { socket.close() }
                }
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connect(socket: BluetoothSocket) {
        // A scan in progress slows a connect down a great deal.
        runCatching {
            (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.cancelDiscovery()
        }
        connectWithin(dispatchers.io, CONNECT_MILLIS, connect = { socket.connect() }, close = { socket.close() })
    }

    private inner class SerialTransport(private val socket: BluetoothSocket) : HuaweiTransport {
        override val classic: Boolean = true
        override val incoming: Channel<ByteArray> = Channel(Channel.UNLIMITED)

        fun readUntilClosed() {
            val buffer = ByteArray(READ_BUFFER)
            try {
                val input = socket.inputStream
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) incoming.trySend(buffer.copyOf(read))
                }
                incoming.close(IOException("the band closed the channel"))
            } catch (closed: IOException) {
                // Android throws on a socket closed under the read instead of returning -1.
                incoming.close(closed)
            }
        }

        override suspend fun write(frame: ByteArray) = withContext(dispatchers.io) {
            try {
                socket.outputStream.write(frame)
                socket.outputStream.flush()
            } catch (closed: IOException) {
                throw HuaweiLinkLostException(closed)
            }
        }
    }

    /** The band's GATT service: frames written to one characteristic, the band's notified on the other. */
    private suspend fun <T> overGatt(address: String, body: suspend (HuaweiTransport) -> T): T {
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val gatt = GattLink(
            context = context,
            address = address,
            log = log::log,
            failure = { HuaweiUnreachableException(it) },
            onNotification = { characteristic, value ->
                if (characteristic.uuid == NOTIFY) incoming.trySend(value.copyOf())
            },
        )
        try {
            try {
                gatt.dial(gatt.peripheral())
            } catch (error: GattLinkException) {
                throw HuaweiUnreachableException("the band did not answer", error)
            }
            val mtu = gatt.requestMtu(DESIRED_MTU)
            val service = gatt.discoverServices().firstOrNull { it.uuid == SERVICE }
                ?: throw HuaweiUnreachableException("not a Huawei band")
            val write = service.getCharacteristic(WRITE) ?: throw HuaweiUnreachableException("not a Huawei band")
            val notify = service.getCharacteristic(NOTIFY) ?: throw HuaweiUnreachableException("not a Huawei band")
            write.writeType = if (write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
            gatt.subscribe(notify)
            log.log("GATT service open, MTU $mtu")
            val transport = GattTransport(gatt, write, incoming, chunk = minOf(mtu - ATT_OVERHEAD, MAX_ATTRIBUTE))
            return coroutineScope {
                val dropped = launch {
                    gatt.onDisconnected.first()
                    incoming.close(IOException("the link dropped"))
                }
                try {
                    body(transport)
                } finally {
                    dropped.cancel()
                }
            }
        } finally {
            gatt.close()
            incoming.close()
        }
    }

    private class GattTransport(
        private val gatt: GattLink,
        private val characteristic: BluetoothGattCharacteristic,
        override val incoming: Channel<ByteArray>,
        private var chunk: Int,
    ) : HuaweiTransport {
        override val classic: Boolean = false

        override fun limitWrites(bytes: Int) {
            if (bytes in 1 until chunk) chunk = bytes
        }

        override suspend fun write(frame: ByteArray) {
            var at = 0
            while (at < frame.size) {
                val end = minOf(frame.size, at + chunk)
                try {
                    gatt.write(characteristic, frame.copyOfRange(at, end))
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    throw HuaweiLinkLostException(error)
                }
                at = end
            }
        }
    }

    private companion object {
        val SERIAL: UUID = UUID.fromString(HuaweiWatches.SERIAL_SERVICE)
        val SERVICE: UUID = UUID.fromString(HuaweiWatches.GATT_SERVICE)
        val WRITE: UUID = UUID.fromString(HuaweiWatches.GATT_WRITE)
        val NOTIFY: UUID = UUID.fromString(HuaweiWatches.GATT_NOTIFY)
        const val CONNECT_MILLIS = 20_000L
        const val READ_BUFFER = 4096
        const val DESIRED_MTU = 247
        const val ATT_OVERHEAD = 3

        /** The longest value one ATT write carries; Android refuses a longer one. */
        const val MAX_ATTRIBUTE = 512
        const val HELD_TTL_MILLIS = 15_000L
        const val HELD_RENEW_MILLIS = 5_000L
    }
}

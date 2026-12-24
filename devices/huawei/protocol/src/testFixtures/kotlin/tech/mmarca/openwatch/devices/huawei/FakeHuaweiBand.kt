package tech.mmarca.openwatch.devices.huawei

import java.security.SecureRandom
import kotlinx.coroutines.channels.Channel

/**
 * A band behind the transport, as the protocol's description has it: the band's side of each
 * handshake, a sealed session whose commands a test answers, and the faults a test asks for. It
 * is written from the same description as the phone's side, so it holds that side to itself and
 * to the layouts, not to a real band: that is the hardware check's part.
 */
public class FakeHuaweiBand(
    public val handshake: Handshake = Handshake.HICHAIN3,
    override val classic: Boolean = true,
    public val authVersion: Int = 1,
    /** 1 for a HiChain Lite band whose digest is PBKDF2. */
    public val authAlgo: Int = 0,
    /** 1 for a band that seals with AES-GCM without pairing by HiChain 3. */
    public val encryptMethod: Int = 0,
    public val address: String = "AA:BB:CC:DD:EE:FF",
    public val sliceSize: Int = 1022,
) : HuaweiTransport {

    public enum class Handshake(public val supportType: Int) { PLAIN(0), LITE(2), HICHAIN(1), HICHAIN3(4) }

    override val incoming: Channel<ByteArray> = Channel(Channel.UNLIMITED)

    /** The PIN the band hands over to whoever asks. */
    public val pin: ByteArray = ByteArray(64) { (it * 7 + 3).toByte() }

    /** The token a HiChain pairing left, by the id of the phone it was made with. */
    public val tokens: MutableMap<String, ByteArray> = mutableMapOf()

    /** The session key a plain or HiChain Lite pairing handed over. */
    public var keptKey: ByteArray? = null

    /** What the band answers when asked whether it is free. */
    public var status: Int = 1

    /** Commands the band takes and does not answer, as on a link that loses one. */
    public val silent: MutableSet<Pair<Int, Int>> = mutableSetOf()

    /** A HiChain run is answered with this error code. */
    public var hiChainError: Int? = null

    /** The band's answers arrive in pieces of this many bytes, as a narrow radio delivers them. */
    public var deliverIn: Int? = null

    /** What the band answers to a sealed command: the body of its answer, or null for none. */
    public val commands: MutableMap<Pair<Int, Int>, (HuaweiTlv) -> HuaweiTlv?> = mutableMapOf()

    /** Every message the phone sent, opened. */
    public val received: MutableList<HuaweiPacket> = mutableListOf()

    /** The most the band was told the phone writes at once; null when it was not told. */
    public var writeLimit: Int? = null
        private set

    private val random = SecureRandom()
    private val reader = HuaweiFrameReader()
    private val serverNonce = bytes(16)
    private val params = HuaweiLinkParams(
        protocolVersion = 2,
        sliceSize = sliceSize,
        maxWrite = MAX_WRITE,
        authVersion = authVersion,
        serverNonce = serverNonce,
        deviceSupportType = handshake.supportType,
        authAlgo = authAlgo,
        encryptMethod = encryptMethod,
    )
    private val auth = HuaweiAuth(params, lite = handshake == Handshake.LITE)
    private var cipher: HuaweiSessionCipher? = null
    private var counter = 0L
    private var firstKey: ByteArray? = null
    private var run: Run? = null

    /** Whether a session is open and its messages sealed. */
    public val isSealed: Boolean get() = cipher != null

    override fun limitWrites(bytes: Int) {
        writeLimit = bytes
    }

    override suspend fun write(frame: ByteArray) {
        for (packet in reader.feed(frame)) {
            val opened = opened(packet)
            received += opened
            if ((opened.serviceId to opened.commandId) in silent) continue
            if (opened.isRaw) rawReceived(opened) else answer(opened)
        }
    }

    /**
     * The session revoked, as a Band 11 revokes it about 25 seconds into a link: every message but
     * the handshake's is refused (100004), in plain, while the link stays up.
     */
    public var revoked: Boolean = false

    /** Revokes the session ([revoked]) once this many messages after the handshake were answered. */
    public var revokeAfter: Int? = null
    private var answeredInSession = 0

    /** What the band does with a raw message from the phone, a piece of a file: nothing, unless a test says. */
    public var rawReceived: (HuaweiPacket) -> Unit = {}

    /** Sends a message of the band's own accord. */
    public fun push(serviceId: Int, commandId: Int, body: HuaweiTlv, sealed: Boolean = true) {
        reply(serviceId, commandId, body, sealed)
    }

    /** Sends a raw message of the band's own accord: a file's data block, sealed as a whole when [sealed]. */
    public fun pushRaw(serviceId: Int, commandId: Int, body: ByteArray, sealed: Boolean = true) {
        val bytes = if (sealed) {
            (cipher ?: throw HuaweiProtocolException("no session to seal under")).seal(body).encode()
        } else {
            body
        }
        for (frame in HuaweiFrames.encode(serviceId, commandId, bytes, sliceSize)) incoming.trySend(frame)
    }

    /** Drops the link. */
    public fun drop() {
        incoming.close(java.io.IOException("the link dropped"))
    }

    private fun opened(packet: HuaweiPacket): HuaweiPacket {
        // A raw message is sealed as a whole, or sent as it is.
        if (packet.isRaw && packet.body.firstOrNull() != HuaweiSessionCipher.TAG_SEALED.toByte()) return packet
        val body = packet.tlv()
        if (body.byte(HuaweiSessionCipher.TAG_SEALED) != 1) return packet
        val key = cipher ?: throw HuaweiProtocolException("a sealed message before the session")
        return HuaweiPacket(packet.serviceId, packet.commandId, key.open(body))
    }

    private fun answer(packet: HuaweiPacket) {
        val body = packet.tlv()
        if (packet.serviceId != DEVICE_CONFIG || packet.commandId !in HANDSHAKE) {
            revokeAfter?.let { if (answeredInSession >= it) revoked = true }
            answeredInSession++
            if (revoked) {
                reply(packet.serviceId, packet.commandId, huaweiTlv { int(0x7F, REFUSED) }, sealed = false)
                return
            }
            commands[packet.serviceId to packet.commandId]?.invoke(body)?.let {
                reply(packet.serviceId, packet.commandId, it, sealed = true)
            }
            return
        }
        val answer = when (packet.commandId) {
            LINK_PARAMS -> linkParams()
            STATUS -> huaweiTlv { byte(0x01, status) }
            NEGOTIATE -> negotiation()
            PIN -> sealedPin()
            AUTH -> proof(body)
            BOND_PARAMS -> bondParams()
            BOND -> bond(body)
            else -> hiChain(body)
        }
        reply(DEVICE_CONFIG, packet.commandId, answer, sealed = false)
    }

    private fun reply(serviceId: Int, commandId: Int, body: HuaweiTlv, sealed: Boolean) {
        val bytes = if (sealed) {
            (cipher ?: throw HuaweiProtocolException("no session to seal under")).seal(body.encode()).encode()
        } else {
            body.encode()
        }
        for (frame in HuaweiFrames.encode(serviceId, commandId, bytes, sliceSize)) {
            val pieces = deliverIn?.let { size -> frame.asList().chunked(size).map { it.toByteArray() } } ?: listOf(frame)
            for (piece in pieces) incoming.trySend(piece)
        }
    }

    private fun linkParams(): HuaweiTlv = huaweiTlv {
        byte(0x01, params.protocolVersion)
        short(0x02, sliceSize)
        short(0x03, MAX_WRITE)
        short(0x04, 0)
        bytes(0x05, byteArrayOf(0, authVersion.toByte()) + serverNonce)
        if (handshake != Handshake.PLAIN) byte(0x07, handshake.supportType)
        if (authAlgo != 0) byte(0x08, authAlgo)
        byte(0x09, 0)
        if (encryptMethod != 0) byte(0x0C, encryptMethod)
    }

    /** The handshake the band settles on, as each kind of band names it. */
    private fun negotiation(): HuaweiTlv = huaweiTlv {
        when (handshake) {
            Handshake.HICHAIN3 -> {
                byte(0x01, 4)
                byte(0x02, 1)
            }
            Handshake.HICHAIN -> byte(0x01, 1)
            else -> byte(0x02, 1)
        }
    }

    private fun sealedPin(): HuaweiTlv {
        val iv = bytes(16)
        val key = when (authVersion) {
            1, 4 -> "70FB6C24035FDB552F38898AEEDE3F69"
            2 -> "93ACDEF76ACB09857DBFE5261AABCD78"
            else -> "9C2763A9CCE134766DE3FF6118200553"
        }.huaweiHexBytes()
        val sealed = if (encryptMethod == 1) HuaweiCipher.aesGcmEncrypt(key, iv, pin) else HuaweiCipher.aesCbcEncrypt(key, iv, pin)
        return huaweiTlv {
            bytes(0x01, sealed)
            bytes(0x02, iv)
        }
    }

    /** The proof of the two older handshakes: the phone's is checked, the band's given back. */
    private fun proof(body: HuaweiTlv): HuaweiTlv {
        val clientNonce = body.bytes(0x02)!!.copyOfRange(2, 18)
        val nonce = serverNonce + clientNonce
        val key = if (handshake == Handshake.LITE) pin else null
        val expected = auth.challenge(key, nonce)
        if (!expected.copyOf(32).contentEquals(body.bytes(0x01))) return huaweiTlv { int(0x7F, 0x0001E079) }
        firstKey = expected.copyOfRange(32, 48)
        // Over Classic the plain handshake ends here: the session's key is the one kept from the pairing.
        if (handshake == Handshake.PLAIN && classic) keptKey?.let(::open)
        return huaweiTlv { bytes(0x01, auth.response(key, nonce).copyOf(32)) }
    }

    private fun bond(body: HuaweiTlv): HuaweiTlv {
        val wrapKey = if (handshake == Handshake.LITE) firstKey!! else auth.bondKey(address)
        val iv = body.bytes(0x07)!!
        val sealed = body.bytes(0x06)!!
        val key = if (encryptMethod == 1) HuaweiCipher.aesGcmDecrypt(wrapKey, iv, sealed) else HuaweiCipher.aesCbcDecrypt(wrapKey, iv, sealed)
        keptKey = key
        open(key)
        return huaweiTlv { empty(0x01) }
    }

    private fun open(key: ByteArray) {
        cipher = HuaweiSessionCipher(key, params.sealsWithGcm, params.randomIv, counter, random)
    }

    /** Makes the band count its messages from [value], as one that has bonded before does. */
    public fun countFrom(value: Long) {
        counter = value
    }

    /** Whether the band holds a key already, and the count its messages go on from. */
    private fun bondParams(): HuaweiTlv {
        val kept = keptKey
        // A plain band that holds the phone's key is sent none again: its session opens here.
        if (kept != null && handshake == Handshake.PLAIN) open(kept)
        return huaweiTlv {
            byte(0x01, if (kept != null) 1 else 0)
            int(0x09, counter.toInt())
        }
    }

    private fun hiChain(body: HuaweiTlv): HuaweiTlv {
        hiChainError?.let { code ->
            return huaweiTlv {
                string(0x01, HuaweiJson.write(mapOf("payload" to mapOf("errorCode" to code))))
                byte(0x04, 0)
            }
        }
        val message = HuaweiJson.parseObject(body.string(0x01)!!)
        val payload = message["payload"] as Map<*, *>
        val operation = body.byte(0x02)!!
        val step = (message["message"] as Long).toInt() and 0x0F
        fun hex(name: String) = (payload[name] as String).huaweiHexBytes()
        fun json(fields: Map<String, Any?>) = huaweiTlv {
            // As a real band: its text ends in a zero byte.
            string(0x01, HuaweiJson.write(mapOf("message" to step, "payload" to fields)) + "\u0000")
            byte(0x04, 0)
        }
        when {
            step == 1 -> {
                val phone = hex("peerAuthId")
                val phoneId = phone.toString(Charsets.UTF_8)
                val secret = if (operation == HuaweiHiChain.OPERATION_PAIR) {
                    HuaweiCipher.sha256(pin.huaweiHex().toByteArray(Charsets.UTF_8))
                } else {
                    // A phone the band never paired with proves nothing: any secret refuses it.
                    tokens[phoneId] ?: bytes(32)
                }
                val started = Run(operation, phoneId, phone, hex("isoSalt"), bytes(16), HuaweiCipher.hmacSha256(secret, hex("seed")))
                run = started
                return json(
                    mapOf(
                        "isoSalt" to started.randBand.huaweiHex(),
                        "peerAuthId" to BAND_ID.huaweiHex(),
                        "peerUserType" to 0,
                        "token" to HuaweiCipher.hmacSha256(started.psk, started.randBand + started.randPhone + phone + BAND_ID).huaweiHex(),
                    ),
                )
            }
            step == 2 -> {
                val current = run!!
                val expected = HuaweiCipher.hmacSha256(current.psk, current.randPhone + current.randBand + BAND_ID + current.phone)
                if (!expected.contentEquals(hex("token"))) return json(mapOf("errorCode" to 0x2001))
                return json(mapOf("returnCodeMac" to HuaweiCipher.hmacSha256(current.psk, ByteArray(4)).huaweiHex()))
            }
            payload.containsKey("encData") -> {
                val current = run!!
                val challenge = HuaweiCipher.aesGcmDecrypt(current.sessionKey, hex("nonce"), hex("encData"), HuaweiHiChain.EXCHANGE_AAD)
                val token = bytes(32)
                current.token = token
                val nonce = bytes(12)
                return json(
                    mapOf(
                        "nonce" to nonce.huaweiHex(),
                        "encAuthToken" to HuaweiCipher.aesGcmEncrypt(current.sessionKey, nonce, token, challenge).huaweiHex(),
                    ),
                )
            }
            else -> {
                val current = run!!
                HuaweiCipher.aesGcmDecrypt(current.sessionKey, hex("nonce"), hex("encResult"), HuaweiHiChain.RESULT_AAD)
                if (current.operation == HuaweiHiChain.OPERATION_PAIR) {
                    tokens[current.phoneId] = current.token!!
                } else {
                    open(HuaweiCipher.hkdfSha256(current.sessionKey, current.salt, HuaweiHiChain.RETURN_KEY_INFO, 32))
                }
                return huaweiTlv { byte(0x04, 1) }
            }
        }
    }

    private fun bytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    private class Run(
        val operation: Int,
        val phoneId: String,
        val phone: ByteArray,
        val randPhone: ByteArray,
        val randBand: ByteArray,
        val psk: ByteArray,
    ) {
        var token: ByteArray? = null
        val salt: ByteArray get() = randPhone + randBand
        val sessionKey: ByteArray by lazy { HuaweiCipher.hkdfSha256(psk, salt, HuaweiHiChain.SESSION_KEY_INFO, 32) }
    }

    private companion object {
        const val DEVICE_CONFIG = 0x01
        const val LINK_PARAMS = 0x01
        const val BOND = 0x0E
        const val BOND_PARAMS = 0x0F
        const val AUTH = 0x13
        const val STATUS = 0x16
        const val HICHAIN = 0x28
        const val PIN = 0x2C
        const val NEGOTIATE = 0x33
        const val REFUSED = 100004
        val HANDSHAKE = setOf(LINK_PARAMS, BOND, BOND_PARAMS, AUTH, STATUS, HICHAIN, PIN, NEGOTIATE)
        const val MAX_WRITE = 990
        val BAND_ID = "62C8452921C296BC8155A881C2D7CAC8".toByteArray(Charsets.UTF_8)
    }
}

package tech.mmarca.openwatch.devices.huawei

import java.security.SecureRandom
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The band refused the pairing or the key: its error code when it gave one. */
public class HuaweiPairingRefusedException(public val code: Int?, message: String) : HuaweiProtocolException(message)

/**
 * HiChain, the handshake of the newer bands: two runs of the same four-step exchange of JSON
 * messages, each proving a shared secret both ways and deriving a key from it.
 *
 * The first run ([OPERATION_PAIR]) happens once, when the phone pairs: its secret is the PIN the
 * band hands over, and it leaves the token the band will know the phone by ([pair]). The second
 * ([OPERATION_BIND]) opens every session: its secret is that token, and it leaves the session
 * key ([bind]). So the token is what the phone keeps; the session key lives as long as the link.
 */
internal class HuaweiHiChain(
    private val link: HuaweiLink,
    private val identity: HuaweiIdentity,
    private val random: SecureRandom,
    private val now: () -> Long,
) {
    private val self = identity.androidId.toByteArray(Charsets.UTF_8)

    /** Pairs with the band under its [pin] and returns the token it now knows the phone by. */
    suspend fun pair(pin: ByteArray): ByteArray {
        val run = Run(OPERATION_PAIR, HuaweiCipher.sha256(pin.huaweiHex().toByteArray(Charsets.UTF_8)))
        // The wearer may have to accept the pairing on the band before it answers.
        run.prove(firstAnswer = CONFIRM_ON_BAND)
        val challenge = bytes(16)
        val nonce = bytes(GCM_NONCE)
        val answer = run.exchange(
            step = 3,
            payload = linkedMapOf(
                "nonce" to nonce.huaweiHex(),
                "encData" to HuaweiCipher.aesGcmEncrypt(run.sessionKey, nonce, challenge, EXCHANGE_AAD).huaweiHex(),
            ),
        )
        val token = HuaweiCipher.aesGcmDecrypt(
            key = run.sessionKey,
            iv = answer.hex("nonce"),
            sealed = answer.hex("encAuthToken"),
            aad = challenge,
        )
        run.finish(step = 4)
        return token
    }

    /** Proves the [token] of an earlier pairing and returns the session's key. */
    suspend fun bind(token: ByteArray): ByteArray {
        val run = Run(OPERATION_BIND, token)
        run.prove(firstAnswer = HuaweiLink.REPLY)
        // A session has no third step: the fourth goes out under the third's number.
        run.finish(step = 3)
        return HuaweiCipher.hkdfSha256(run.sessionKey, run.salt, RETURN_KEY_INFO, SESSION_KEY_SIZE)
    }

    private fun bytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    /** One run of the exchange, under one request id. */
    private inner class Run(private val operation: Int, private val secret: ByteArray) {
        private val requestId = now()
        private val randSelf = bytes(16)
        private val seed = bytes(32)
        private lateinit var randPeer: ByteArray
        private lateinit var psk: ByteArray

        val salt: ByteArray get() = randSelf + randPeer
        val sessionKey: ByteArray by lazy { HuaweiCipher.hkdfSha256(psk, salt, SESSION_KEY_INFO, SESSION_KEY_SIZE) }

        /** Steps one and two: each side proves the secret over both sides' random values and ids. */
        suspend fun prove(firstAnswer: Duration) {
            val first = linkedMapOf<String, Any?>(
                "isoSalt" to randSelf.huaweiHex(),
                "peerAuthId" to self.huaweiHex(),
                "operationCode" to operation,
                "seed" to seed.huaweiHex(),
                "peerUserType" to 0,
            )
            if (operation == OPERATION_BIND) {
                first["pkgName"] = "com.huawei.devicegroupmanage"
                first["serviceType"] = GROUP_ID
                first["keyLength"] = SESSION_KEY_SIZE
            }
            val one = exchange(step = 1, payload = first, timeout = firstAnswer)
            randPeer = one.hex("isoSalt")
            val peer = one.hex("peerAuthId")
            psk = HuaweiCipher.hmacSha256(secret, seed)
            val expected = HuaweiCipher.hmacSha256(psk, randPeer + randSelf + self + peer)
            if (!expected.contentEquals(one.hex("token"))) {
                throw HuaweiPairingRefusedException(null, "the band's proof does not match the key")
            }
            val two = exchange(
                step = 2,
                payload = linkedMapOf(
                    "peerAuthId" to self.huaweiHex(),
                    "token" to HuaweiCipher.hmacSha256(psk, randSelf + randPeer + peer + self).huaweiHex(),
                ),
            )
            if (!HuaweiCipher.hmacSha256(psk, RESULT_OK).contentEquals(two.hex("returnCodeMac"))) {
                throw HuaweiPairingRefusedException(null, "the band did not accept the proof")
            }
        }

        /** The closing step: the result, sealed under the run's key. The band answers without JSON. */
        suspend fun finish(step: Int) {
            val nonce = bytes(GCM_NONCE)
            exchange(
                step = step,
                payload = linkedMapOf(
                    "nonce" to nonce.huaweiHex(),
                    "encResult" to HuaweiCipher.aesGcmEncrypt(sessionKey, nonce, RESULT_OK, RESULT_AAD).huaweiHex(),
                    "operationCode" to operation,
                ),
                last = true,
            )
        }

        /** Sends step [step]'s [payload] and returns the payload of the band's answer (empty for the last). */
        suspend fun exchange(
            step: Int,
            payload: Map<String, Any?>,
            timeout: Duration = HuaweiLink.REPLY,
            last: Boolean = false,
        ): Payload {
            val body = LinkedHashMap<String, Any?>()
            body["version"] = linkedMapOf("minVersion" to "1.0.0", "currentVersion" to "2.0.16")
            body.putAll(payload)
            val message = LinkedHashMap<String, Any?>()
            message["authForm"] = 0
            message["payload"] = body
            message["groupAndModuleVersion"] = "2.0.1"
            message["message"] = if (operation == OPERATION_BIND) step or 0x10 else step
            if (operation == OPERATION_PAIR) {
                message["requestId"] = requestId.toString()
                message["groupId"] = GROUP_ID
                message["groupName"] = "health_group_name"
                message["groupOp"] = 2
                message["groupType"] = 256
                message["peerDeviceId"] = identity.androidId
                message["connDeviceId"] = identity.androidId
                message["appId"] = "com.huawei.health"
                message["ownerName"] = ""
            } else if (step <= 2) {
                message["isDeviceLevel"] = false
            }
            val answer = link.request(
                SERVICE,
                COMMAND,
                huaweiTlv {
                    string(0x01, HuaweiJson.write(message))
                    byte(0x02, operation)
                    long(0x03, requestId)
                },
                sealed = false,
                timeout = timeout,
            ).tlv()
            // A type other than zero is the band's closing answer, which carries nothing to read.
            if ((answer.byte(0x04) ?: 0) != 0) {
                if (!last) throw HuaweiPairingRefusedException(null, "the band ended the exchange early")
                return Payload(emptyMap<String, Any?>())
            }
            val text = answer.string(0x01) ?: throw HuaweiProtocolException("a HiChain answer without its text")
            val fields: Map<*, *> = HuaweiJson.parseObject(text)["payload"] as? Map<*, *> ?: emptyMap<String, Any?>()
            val read = Payload(fields)
            read.errorCode?.let { if (it != 0) throw HuaweiPairingRefusedException(it, "the band refused the exchange") }
            return read
        }
    }

    /** The payload of one of the band's answers. */
    private class Payload(private val fields: Map<*, *>) {
        val errorCode: Int? get() = (fields["errorCode"] as? Number)?.toInt()

        fun hex(name: String): ByteArray =
            (fields[name] as? String)?.huaweiHexBytes() ?: throw HuaweiProtocolException("a HiChain answer lacks a field")
    }

    internal companion object {
        const val SERVICE = 0x01
        const val COMMAND = 0x28
        const val OPERATION_PAIR = 1
        const val OPERATION_BIND = 2
        const val SESSION_KEY_SIZE = 32
        const val GCM_NONCE = 12

        /** The group every band and the vendor's app name: a constant of the protocol. */
        const val GROUP_ID = "7B0BC0CBCE474F6C238D9661C63400B797B166EA7849B3A370FC73A9A236E989"

        val CONFIRM_ON_BAND: Duration = 30.seconds
        val RESULT_OK = ByteArray(4)
        val SESSION_KEY_INFO = "hichain_iso_session_key".toByteArray(Charsets.UTF_8)
        val RETURN_KEY_INFO = "hichain_return_key".toByteArray(Charsets.UTF_8)
        val EXCHANGE_AAD = "hichain_iso_exchange".toByteArray(Charsets.UTF_8)
        val RESULT_AAD = "hichain_iso_result".toByteArray(Charsets.UTF_8)
    }
}

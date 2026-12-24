package tech.mmarca.openwatch.devices.huawei

import java.security.SecureRandom

/**
 * The secrets and digests of the two older handshakes (the plain one and HiChain Lite), which
 * prove to the band that the phone speaks its protocol with keys every band of a protocol
 * version shares. Which of them a band wants is in [HuaweiLinkParams].
 */
internal class HuaweiAuth(private val params: HuaweiLinkParams, private val lite: Boolean) {

    /** The secret a digest starts from: the same in every band of an auth version. */
    private fun digestSecret(): ByteArray = when (params.authVersion) {
        1, 4 -> DIGEST_SECRET_V1
        2 -> DIGEST_SECRET_V2
        else -> DIGEST_SECRET_V3
    }.copyOf()

    /**
     * The 64 bytes the phone's challenge and the band's answer are taken from. [nonce] is the
     * band's nonce followed by the phone's; [key] is the PIN the band handed over, or with auth
     * version 2 the session key, and counts only in HiChain Lite.
     */
    fun digest(message: ByteArray, key: ByteArray?, nonce: ByteArray): ByteArray {
        if (!lite) {
            val first = HuaweiCipher.hmacSha256(digestSecret() + message, nonce)
            return HuaweiCipher.hmacSha256(first, nonce) + first
        }
        if (key == null) throw HuaweiProtocolException("the band asks for a key the pairing has not made")
        if (params.authVersion == 2) {
            val keyed = key + message
            return (HuaweiCipher.hmacSha256(keyed, nonce) + keyed).copyOf(DIGEST_SIZE)
        }
        val hashed = HuaweiCipher.sha256(key.huaweiHex().toByteArray(Charsets.UTF_8))
        val secret = digestSecret()
        for (index in secret.indices) secret[index] = (secret[index].toInt() xor hashed[index].toInt()).toByte()
        val keyed = secret + message
        val first = if (params.authAlgo == 1) {
            HuaweiCipher.pbkdf2Sha256(keyed.huaweiHex(), nonce.huaweiHex(), PBKDF2_ROUNDS, PBKDF2_BITS)
        } else {
            HuaweiCipher.hmacSha256(keyed, nonce)
        }
        return HuaweiCipher.hmacSha256(first, nonce) + first
    }

    fun challenge(key: ByteArray?, nonce: ByteArray): ByteArray =
        digest(if (!lite && params.authVersion == 4) MESSAGE_CHALLENGE_V4 else MESSAGE_CHALLENGE, key, nonce)

    fun response(key: ByteArray?, nonce: ByteArray): ByteArray = digest(MESSAGE_RESPONSE, key, nonce)

    /** The key the session key travels under in the plain handshake: made of the band's own address. */
    fun bondKey(bandAddress: String): ByteArray {
        val (first, second) = if (params.authVersion == 1) SECRET_1_V1 to SECRET_2_V1 else SECRET_1_V23 to SECRET_2_V23
        val address = (bandAddress.replace(":", "") + "0000").toByteArray(Charsets.UTF_8)
        if (address.size != KEY_SIZE) throw HuaweiProtocolException("not a Bluetooth address")
        val mixed = ByteArray(KEY_SIZE) { (((first[it].toInt() and 0xFF) shl 4) xor (second[it].toInt() and 0xFF)).toByte() }
        val hashed = HuaweiCipher.sha256(mixed)
        val last = ByteArray(KEY_SIZE) { (((hashed[it].toInt() and 0xFF) shr 6) xor (address[it].toInt() and 0xFF)).toByte() }
        return HuaweiCipher.sha256(last).copyOf(KEY_SIZE)
    }

    /** The session key sealed for the band under [key]. */
    fun wrapKey(sessionKey: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        if (params.encryptMethod == 1) HuaweiCipher.aesGcmEncrypt(key, iv, sessionKey) else HuaweiCipher.aesCbcEncrypt(key, iv, sessionKey)

    /** The PIN the band hands over on request, which only its digest secret opens. */
    fun openPin(sealed: ByteArray, iv: ByteArray): ByteArray =
        if (params.encryptMethod == 1) HuaweiCipher.aesGcmDecrypt(digestSecret(), iv, sealed) else HuaweiCipher.aesCbcDecrypt(digestSecret(), iv, sealed)

    internal companion object {
        const val KEY_SIZE = 16
        const val DIGEST_SIZE = 64
        private const val PBKDF2_ROUNDS = 1000
        private const val PBKDF2_BITS = 256

        private val MESSAGE_CHALLENGE = byteArrayOf(0x01, 0x00)
        private val MESSAGE_CHALLENGE_V4 = byteArrayOf(0x04, 0x00)
        private val MESSAGE_RESPONSE = byteArrayOf(0x01, 0x10)

        // The keys the vendor's app carries: every phone has them, so they prove a protocol, not a person.
        private val SECRET_1_V1 = "6F756A796D777134636C763933373879".huaweiHexBytes()
        private val SECRET_2_V1 = "6231306A676664397937767375646139".huaweiHexBytes()
        private val SECRET_1_V23 = "555386FC632007AA86493522B86AE25C".huaweiHexBytes()
        private val SECRET_2_V23 = "33079BC57A886D3CF56137096F228000".huaweiHexBytes()
        private val DIGEST_SECRET_V1 = "70FB6C24035FDB552F38898AEEDE3F69".huaweiHexBytes()
        private val DIGEST_SECRET_V2 = "93ACDEF76ACB09857DBFE5261AABCD78".huaweiHexBytes()
        private val DIGEST_SECRET_V3 = "9C2763A9CCE134766DE3FF6118200553".huaweiHexBytes()
    }
}

/**
 * Seals and opens a session's messages. A sealed body is three tagged values: `7C` (1), `7D` the
 * 16-byte IV, `7E` the ciphertext; under them is the body it stands for.
 *
 * The cipher is AES-GCM for a band that says so or pairs by HiChain 3, AES-CBC otherwise. The IV
 * is random for HiChain 3; for the others its last four bytes count the messages sent, from the
 * number the band gave at bonding.
 */
internal class HuaweiSessionCipher(
    private val key: ByteArray,
    private val gcm: Boolean,
    private val randomIv: Boolean,
    private var counter: Long,
    private val random: SecureRandom,
) {
    @Synchronized
    fun nextIv(): ByteArray {
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        if (randomIv) return iv
        counter = if (counter >= COUNTER_MAX) 1 else counter + 1
        for (index in 0 until 4) iv[IV_SIZE - 4 + index] = (counter shr (8 * (3 - index))).toByte()
        return iv
    }

    fun seal(body: ByteArray): HuaweiTlv {
        val iv = nextIv()
        val sealed = if (gcm) HuaweiCipher.aesGcmEncrypt(key, iv, body) else HuaweiCipher.aesCbcEncrypt(key, iv, body)
        return huaweiTlv {
            byte(TAG_SEALED, 1)
            bytes(TAG_IV, iv)
            bytes(TAG_CIPHERTEXT, sealed)
        }
    }

    fun open(sealed: HuaweiTlv): ByteArray {
        val iv = sealed.bytes(TAG_IV) ?: throw HuaweiProtocolException("a sealed message without its IV")
        val body = sealed.bytes(TAG_CIPHERTEXT) ?: throw HuaweiProtocolException("a sealed message without its body")
        return if (gcm) HuaweiCipher.aesGcmDecrypt(key, iv, body) else HuaweiCipher.aesCbcDecrypt(key, iv, body)
    }

    internal companion object {
        const val TAG_SEALED = 0x7C
        const val TAG_IV = 0x7D
        const val TAG_CIPHERTEXT = 0x7E
        const val IV_SIZE = 16
        const val COUNTER_MAX = 0xFFFFFFFFL
    }
}

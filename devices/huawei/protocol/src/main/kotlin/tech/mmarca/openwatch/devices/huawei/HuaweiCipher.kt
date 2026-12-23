package tech.mmarca.openwatch.devices.huawei

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The primitives the protocol is built on, as the platform provides them. */
internal object HuaweiCipher {

    fun aesCbcEncrypt(key: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray = cbc(Cipher.ENCRYPT_MODE, key, iv, plain)

    fun aesCbcDecrypt(key: ByteArray, iv: ByteArray, sealed: ByteArray): ByteArray = cbc(Cipher.DECRYPT_MODE, key, iv, sealed)

    /** The ciphertext with its 16-byte tag after it. */
    fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, plain: ByteArray, aad: ByteArray? = null): ByteArray =
        gcm(Cipher.ENCRYPT_MODE, key, iv, plain, aad)

    fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, sealed: ByteArray, aad: ByteArray? = null): ByteArray =
        gcm(Cipher.DECRYPT_MODE, key, iv, sealed, aad)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    /** HKDF with SHA-256 (RFC 5869): [length] bytes from [secret]. */
    fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val key = hmacSha256(salt, secret)
        var block = ByteArray(0)
        var out = ByteArray(0)
        var counter = 1
        while (out.size < length) {
            block = hmacSha256(key, block + info + counter.toByte())
            out += block
            counter++
        }
        return out.copyOf(length)
    }

    /** PBKDF2 with HMAC-SHA256, the password and the salt as the text the band hashes them as. */
    fun pbkdf2Sha256(password: String, salt: String, iterations: Int, bits: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt.toByteArray(Charsets.UTF_8), iterations, bits))
            .encoded

    private fun cbc(mode: Int, key: ByteArray, iv: ByteArray, input: ByteArray): ByteArray = sealing {
        Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(input)
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, input: ByteArray, aad: ByteArray?): ByteArray = sealing {
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            if (aad != null) updateAAD(aad)
        }.doFinal(input)
    }

    /** A key that does not open what the band sealed is the band's answer, not a fault of the platform's. */
    private inline fun sealing(block: () -> ByteArray): ByteArray = try {
        block()
    } catch (refused: java.security.GeneralSecurityException) {
        throw HuaweiProtocolException("the key does not fit what was sealed", refused)
    }

    private const val GCM_TAG_BITS = 128
}

/** Bytes as the band writes them in text: upper-case hexadecimal. */
internal fun ByteArray.huaweiHex(): String = joinToString("") { "%02X".format(it.toInt() and 0xFF) }

/** The bytes of hexadecimal text, either case. */
internal fun String.huaweiHexBytes(): ByteArray {
    if (length % 2 != 0) throw HuaweiProtocolException("hexadecimal text of an odd length")
    return ByteArray(length / 2) { index ->
        val high = Character.digit(this[2 * index], 16)
        val low = Character.digit(this[2 * index + 1], 16)
        if (high < 0 || low < 0) throw HuaweiProtocolException("text that is not hexadecimal")
        ((high shl 4) or low).toByte()
    }
}

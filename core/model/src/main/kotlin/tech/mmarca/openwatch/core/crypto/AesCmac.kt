package tech.mmarca.openwatch.core.crypto

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * AES-CMAC (RFC 4493), the keyed hash an Omron session derives its keys with. Android ships
 * none below API 31, so this builds it from the AES block cipher.
 */
object AesCmac {

    private const val BLOCK = 16
    private const val REDUCTION = 0x87

    /** The 16-byte tag of [message] under a 16-byte [key]. */
    fun tag(key: ByteArray, message: ByteArray): ByteArray {
        // The bare block cipher is the primitive here, not the mode of a message.
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        val first = doubled(aes.doFinal(ByteArray(BLOCK)))
        val whole = message.isNotEmpty() && message.size % BLOCK == 0
        val blocks = if (message.isEmpty()) 1 else (message.size + BLOCK - 1) / BLOCK
        // The last block: as it is under the first subkey, or padded under the second.
        val last = ByteArray(BLOCK)
        val lastStart = (blocks - 1) * BLOCK
        message.copyInto(last, 0, lastStart, message.size)
        if (!whole) last[message.size - lastStart] = 0x80.toByte()
        val subkey = if (whole) first else doubled(first)
        for (i in 0 until BLOCK) last[i] = (last[i].toInt() xor subkey[i].toInt()).toByte()

        var state = ByteArray(BLOCK)
        for (block in 0 until blocks - 1) {
            state = aes.doFinal(ByteArray(BLOCK) { (state[it].toInt() xor message[block * BLOCK + it].toInt()).toByte() })
        }
        return aes.doFinal(ByteArray(BLOCK) { (state[it].toInt() xor last[it].toInt()).toByte() })
    }

    /** [block] times two in the field the cipher's block lives in. */
    private fun doubled(block: ByteArray): ByteArray {
        val out = ByteArray(BLOCK)
        var carry = 0
        for (i in BLOCK - 1 downTo 0) {
            val value = block[i].toInt() and 0xFF
            out[i] = ((value shl 1) or carry).toByte()
            carry = value ushr 7
        }
        if (carry != 0) out[BLOCK - 1] = (out[BLOCK - 1].toInt() xor REDUCTION).toByte()
        return out
    }
}

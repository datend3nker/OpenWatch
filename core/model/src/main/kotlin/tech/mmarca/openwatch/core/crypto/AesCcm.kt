package tech.mmarca.openwatch.core.crypto

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * AES-CCM (RFC 3610), the mode a MiBeacon frame and an Omron session frame are sealed with.
 * Android ships no CCM cipher, so this builds it from the AES block cipher: counter mode for
 * the payload, CBC-MAC for the tag.
 */
object AesCcm {

    private const val BLOCK = 16

    /**
     * [plaintext] sealed: its ciphertext followed by a tag of [tagSize] bytes. Null when the
     * sizes are not ones CCM defines (a nonce of 7 to 13 bytes, an even tag of 4 to 16).
     */
    fun encrypt(
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
        plaintext: ByteArray,
        tagSize: Int,
    ): ByteArray? {
        if (!sizesDefined(nonce.size, tagSize)) return null
        val aes = blockCipher(key)
        val lengthBytes = BLOCK - 1 - nonce.size
        val mac = mac(aes, nonce, lengthBytes, associatedData, plaintext, tagSize)
        val tagMask = aes.doFinal(counterBlock(nonce, lengthBytes, 0))
        val tag = ByteArray(tagSize) { (mac[it].toInt() xor tagMask[it].toInt()).toByte() }
        return counterMode(aes, nonce, lengthBytes, plaintext) + tag
    }

    /**
     * The plaintext, or null when [tag] does not authenticate it, or when the sizes are not
     * ones CCM defines (a nonce of 7 to 13 bytes, an even tag of 4 to 16). Without that check
     * an empty tag would compare no bytes and authenticate anything.
     */
    fun decrypt(
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
        ciphertext: ByteArray,
        tag: ByteArray,
    ): ByteArray? {
        if (!sizesDefined(nonce.size, tag.size)) return null
        val aes = blockCipher(key)
        // The length field takes what the nonce leaves of a block, after the flags byte.
        val lengthBytes = BLOCK - 1 - nonce.size
        val plaintext = counterMode(aes, nonce, lengthBytes, ciphertext)
        val mac = mac(aes, nonce, lengthBytes, associatedData, plaintext, tag.size)
        val tagMask = aes.doFinal(counterBlock(nonce, lengthBytes, 0))
        var difference = 0
        for (i in tag.indices) {
            difference = difference or (mac[i].toInt() xor tagMask[i].toInt() xor tag[i].toInt())
        }
        return plaintext.takeIf { difference == 0 }
    }

    private fun sizesDefined(nonceSize: Int, tagSize: Int): Boolean =
        nonceSize in 7..13 && tagSize in 4..16 && tagSize % 2 == 0

    /** [input] under the counter-mode keystream, from counter 1: the same pass seals and opens. */
    private fun counterMode(aes: Cipher, nonce: ByteArray, lengthBytes: Int, input: ByteArray): ByteArray {
        val output = ByteArray(input.size)
        for (offset in input.indices step BLOCK) {
            val keystream = aes.doFinal(counterBlock(nonce, lengthBytes, offset / BLOCK + 1))
            for (i in offset until minOf(offset + BLOCK, input.size)) {
                output[i] = (input[i].toInt() xor keystream[i - offset].toInt()).toByte()
            }
        }
        return output
    }

    /** The CBC-MAC over the first block, the associated data and [plaintext], before the tag mask. */
    private fun mac(
        aes: Cipher,
        nonce: ByteArray,
        lengthBytes: Int,
        associatedData: ByteArray,
        plaintext: ByteArray,
        tagSize: Int,
    ): ByteArray {
        var mac = aes.doFinal(firstBlock(nonce, lengthBytes, associatedData, plaintext.size, tagSize))
        for (block in (lengthPrefixed(associatedData) + padded(plaintext)).asIterable().chunked(BLOCK)) {
            mac = aes.doFinal(ByteArray(BLOCK) { (mac[it].toInt() xor block[it].toInt()).toByte() })
        }
        return mac
    }

    // CCM is built on the bare block cipher: ECB here is the primitive, not the mode of the message.
    private fun blockCipher(key: ByteArray): Cipher =
        Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        }

    private fun counterBlock(nonce: ByteArray, lengthBytes: Int, counter: Int): ByteArray =
        ByteArray(BLOCK).also { block ->
            block[0] = (lengthBytes - 1).toByte()
            nonce.copyInto(block, 1)
            block.putBigEndian(counter, lengthBytes)
        }

    private fun firstBlock(
        nonce: ByteArray,
        lengthBytes: Int,
        associatedData: ByteArray,
        messageSize: Int,
        tagSize: Int,
    ): ByteArray = ByteArray(BLOCK).also { block ->
        val hasAssociatedData = if (associatedData.isEmpty()) 0 else 0x40
        block[0] = (hasAssociatedData or ((tagSize - 2) / 2 shl 3) or (lengthBytes - 1)).toByte()
        nonce.copyInto(block, 1)
        block.putBigEndian(messageSize, lengthBytes)
    }

    /** The associated data behind its two-byte length, zero-padded to whole blocks. */
    private fun lengthPrefixed(associatedData: ByteArray): ByteArray {
        if (associatedData.isEmpty()) return associatedData
        val prefixed = byteArrayOf((associatedData.size ushr 8).toByte(), associatedData.size.toByte()) +
            associatedData
        return padded(prefixed)
    }

    private fun padded(bytes: ByteArray): ByteArray = bytes.copyOf((bytes.size + BLOCK - 1) / BLOCK * BLOCK)

    /** Writes [value] into the last [width] bytes. */
    private fun ByteArray.putBigEndian(value: Int, width: Int) {
        for (i in 0 until minOf(width, Int.SIZE_BYTES)) {
            this[size - 1 - i] = (value ushr (8 * i)).toByte()
        }
    }
}

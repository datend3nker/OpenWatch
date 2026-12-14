package tech.mmarca.openwatch.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Test

/** RFC 4493's four examples: an empty message, one whole block, a part of a block, four blocks. */
class AesCmacTest {

    private val key = "2b7e151628aed2a6abf7158809cf4f3c".hexToByteArray()
    private val message = (
        "6bc1bee22e409f96e93d7e117393172a" +
            "ae2d8a571e03ac9c9eb76fac45af8e51" +
            "30c81c46a35ce411e5fbc1191a0a52ef" +
            "f69f2445df4f9b17ad2b417be66c3710"
        ).hexToByteArray()

    @Test
    fun `an empty message`() = assertTag("bb1d6929e95937287fa37d129b756746", 0)

    @Test
    fun `one whole block takes the first subkey`() = assertTag("070a16b46b4d4144f79bdd9dd04a287c", 16)

    @Test
    fun `a message that ends inside a block is padded`() = assertTag("dfa66747de9ae63030ca32611497c827", 40)

    @Test
    fun `four whole blocks`() = assertTag("51f0bebf7e3b9d92fc49741779363cfe", 64)

    private fun assertTag(expected: String, length: Int) {
        assertEquals(expected, AesCmac.tag(key, message.copyOf(length)).toHexString())
    }
}

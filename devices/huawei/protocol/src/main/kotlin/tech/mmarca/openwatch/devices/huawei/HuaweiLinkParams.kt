package tech.mmarca.openwatch.devices.huawei

/**
 * What a band says of itself in its first answer, which decides how the rest is spoken: the size
 * of its frames, and which handshake it wants.
 */
public class HuaweiLinkParams(
    public val protocolVersion: Int,
    /** The most one frame holds. */
    public val sliceSize: Int,
    /** The most the band takes in one write. */
    public val maxWrite: Int,
    /** Which of the shared secrets its digests start from. */
    public val authVersion: Int,
    /** The band's half of the nonce the proofs are made over. */
    public val serverNonce: ByteArray,
    /** 0 for the plain handshake, 2 for HiChain Lite, 1 or 3 for HiChain, 4 for HiChain 3. */
    public val deviceSupportType: Int,
    /** 1 when HiChain Lite's digest is PBKDF2. */
    public val authAlgo: Int,
    /** 1 when the session is sealed with AES-GCM. */
    public val encryptMethod: Int,
) {
    /** Whether the band negotiates its handshake (HiChain of any kind) and does not take the plain one. */
    public val negotiates: Boolean get() = deviceSupportType in 1..4

    /** The mode the phone names in the negotiation and, for HiChain Lite, in its proof. */
    public val authMode: Int get() = if (deviceSupportType == 4) 4 else 2

    internal val sealsWithGcm: Boolean get() = encryptMethod == 1 || deviceSupportType == 4

    internal val randomIv: Boolean get() = deviceSupportType == 4

    public companion object {
        public const val SERVICE: Int = 0x01
        public const val COMMAND: Int = 0x01

        /** The four fields a band is asked for. */
        public fun request(): HuaweiTlv = huaweiTlv {
            empty(0x01)
            empty(0x02)
            empty(0x03)
            empty(0x04)
        }

        public fun parse(answer: HuaweiTlv): HuaweiLinkParams {
            val auth = answer.bytes(0x05)
            if (auth == null || auth.size != 2 + NONCE_SIZE) throw HuaweiProtocolException("the band's first answer lacks its nonce")
            return HuaweiLinkParams(
                protocolVersion = answer.byte(0x01) ?: 0,
                sliceSize = answer.int(0x02) ?: HuaweiFrames.DEFAULT_SLICE_SIZE,
                maxWrite = answer.int(0x03) ?: DEFAULT_MAX_WRITE,
                authVersion = auth[1].toInt() and 0xFF,
                serverNonce = auth.copyOfRange(2, auth.size),
                deviceSupportType = answer.byte(0x07) ?: 0,
                authAlgo = answer.byte(0x08) ?: 0,
                encryptMethod = answer.byte(0x0C) ?: 0,
            )
        }

        internal const val NONCE_SIZE = 16
        private const val DEFAULT_MAX_WRITE = 0x14
    }
}

/**
 * How the phone names itself to a band: made up once for each band and kept, since a band
 * remembers who paired with it. None of it is the phone's own: the vendor's app sends its
 * Android id and address, and a band checks neither.
 */
public class HuaweiIdentity(
    /** 32 upper-case hexadecimal characters, which the band keeps as the paired phone's id. */
    public val androidId: String,
    /** An address in the shape of one, `FF:FF:FF:xx:xx:xx`. */
    public val address: String,
    /** The phone's model as text, which a HiChain 3 band is told. */
    public val model: String,
) {
    init {
        require(androidId.length == 32) { "an id of 32 characters" }
        require(address.length == 17) { "an address of 17 characters" }
    }

    /** The address's last six digits, which stand for the phone's serial number. */
    internal val serial: ByteArray get() = address.replace(":", "").substring(6, 12).toByteArray(Charsets.UTF_8)

    public companion object {
        public fun create(random: java.security.SecureRandom, model: String): HuaweiIdentity {
            val id = ByteArray(16).also(random::nextBytes).huaweiHex()
            val tail = ByteArray(3).also(random::nextBytes).joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
            return HuaweiIdentity(androidId = id, address = "FF:FF:FF:$tail", model = model)
        }
    }
}

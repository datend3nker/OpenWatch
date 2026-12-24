package tech.mmarca.openwatch.devices.huawei

import java.security.SecureRandom

/** The band is busy with something that keeps it from a session (an update, a reset). */
public class HuaweiBandBusyException(public val status: Int) : HuaweiProtocolException("the band is not free for a session")

/** The band no longer takes the key this phone kept: it was reset, or paired with another phone. */
public class HuaweiPairingLostException(cause: Throwable? = null) :
    HuaweiProtocolException("the band no longer takes this phone's key", cause)

/** The band wants a handshake this code does not speak. */
public class HuaweiUnsupportedHandshakeException(public val authType: Int) :
    HuaweiProtocolException("the band asks for a handshake that is not supported")

/** Where a handshake is, for whoever shows it. */
public enum class HuaweiHandshakeStep { GREETING, PAIRING, OPENING }

/** What a handshake leaves. */
public class HuaweiSessionStart(
    public val params: HuaweiLinkParams,
    /**
     * What the phone keeps for the next session: the token HiChain left at pairing, or with the
     * older handshakes the session key itself.
     */
    public val authKey: ByteArray,
    /** Whether the band was paired in this handshake, and [authKey] is new. */
    public val paired: Boolean,
)

/**
 * Opens a session on a fresh [link]: asks the band how it speaks, then runs the handshake it
 * wants, pairing first when there is no [storedKey] and [mayPair] allows it. On return the link
 * seals its messages.
 *
 * A band names one of three handshakes. The plain one and HiChain Lite prove shared secrets
 * every band of a protocol version has, and hand the band a session key the phone made up, which
 * it keeps for good. HiChain (and HiChain 3, its newest form) pairs once under a PIN the band
 * hands over, and derives a fresh key each session from the token that pairing left.
 */
public class HuaweiHandshake(
    private val link: HuaweiLink,
    private val identity: HuaweiIdentity,
    /** The band's own address, upper-case with colons, which the plain handshake's key is made of. */
    private val bandAddress: String,
    private val storedKey: ByteArray?,
    /** Only the add-a-device flow pairs; a sync that finds no key says so instead. */
    private val mayPair: Boolean,
    private val random: SecureRandom = SecureRandom(),
    private val now: () -> Long = System::currentTimeMillis,
    private val onStep: (HuaweiHandshakeStep) -> Unit = {},
) {
    public suspend fun run(): HuaweiSessionStart {
        onStep(HuaweiHandshakeStep.GREETING)
        val params = HuaweiLinkParams.parse(
            link.request(HuaweiLinkParams.SERVICE, HuaweiLinkParams.COMMAND, HuaweiLinkParams.request(), sealed = false).tlv(),
        )
        link.sliceSize = params.sliceSize
        link.limitWrites(params.maxWrite)
        if (link.classic) checkFree()
        if (storedKey == null && !mayPair) throw HuaweiPairingLostException()
        return when {
            !params.negotiates -> older(params, lite = false)
            else -> when (val authType = negotiate(params)) {
                AUTH_HICHAIN, 5, 6 -> hiChain(params)
                1, 2 -> older(params, lite = true)
                else -> throw HuaweiUnsupportedHandshakeException(authType)
            }
        }
    }

    /** A band on Bluetooth Classic says first whether it is free. */
    private suspend fun checkFree() {
        val answer = link.request(SERVICE, COMMAND_STATUS, huaweiTlv { empty(0x01) }, sealed = false).tlv()
        // Read signed: the band answers -1 as readily as 0 and 1.
        val status = answer.bytes(0x01)?.firstOrNull()?.toInt() ?: return
        if (status !in -1..1) throw HuaweiBandBusyException(status)
    }

    /** Names the phone and its mode to the band and returns the handshake the band settles on. */
    private suspend fun negotiate(params: HuaweiLinkParams): Int {
        val answer = link.request(
            SERVICE,
            COMMAND_NEGOTIATE,
            huaweiTlv {
                byte(0x01, params.authMode)
                // 1 for a phone that asks to pair or open a session; the vendor's app sends 2 where it reconnects.
                byte(0x02, 1)
                string(0x05, identity.androidId)
                byte(0x03, 1)
                byte(0x04, 0)
                if (params.authMode == 4) {
                    empty(0x06)
                    string(0x07, identity.model)
                }
                if (params.encryptMethod == 1) byte(0x0D, 1)
            },
            sealed = false,
        ).tlv()
        var authType = -1
        var mask = 0
        when (answer.byte(0x01)) {
            1 -> authType = AUTH_HICHAIN
            4 -> mask = 4
        }
        answer.byte(0x02)?.let { authType = it xor mask }
        answer.byte(0x7F)?.let { authType = it }
        return authType
    }

    private suspend fun hiChain(params: HuaweiLinkParams): HuaweiSessionStart {
        val chain = HuaweiHiChain(link, identity, random, now)
        var token = storedKey
        var paired = false
        if (token == null) {
            onStep(HuaweiHandshakeStep.PAIRING)
            token = chain.pair(pin(HuaweiAuth(params, lite = false)))
            paired = true
        }
        onStep(HuaweiHandshakeStep.OPENING)
        val sessionKey = try {
            chain.bind(token)
        } catch (refused: HuaweiPairingRefusedException) {
            // A token the band took a moment ago and refuses now is a fault; an old one it refuses is a lost pairing.
            if (paired) throw refused else throw HuaweiPairingLostException(refused)
        }
        // HiChain bonds nothing, so the band names no starting count.
        link.cipher = HuaweiSessionCipher(sessionKey, params.sealsWithGcm, params.randomIv, counter = 0, random)
        return HuaweiSessionStart(params, token, paired)
    }

    /** The plain handshake and HiChain Lite: a proof both ways, then the session key handed to the band. */
    private suspend fun older(params: HuaweiLinkParams, lite: Boolean): HuaweiSessionStart {
        onStep(if (storedKey == null) HuaweiHandshakeStep.PAIRING else HuaweiHandshakeStep.OPENING)
        val auth = HuaweiAuth(params, lite)
        val sessionKey = storedKey ?: ByteArray(HuaweiAuth.KEY_SIZE).also(random::nextBytes)
        val proofKey = when {
            !lite -> null
            params.authVersion == 2 -> sessionKey
            else -> pin(auth)
        }
        val clientNonce = ByteArray(HuaweiLinkParams.NONCE_SIZE).also(random::nextBytes)
        val nonce = params.serverNonce + clientNonce
        val challenge = auth.challenge(proofKey, nonce)
        val answer = link.request(
            SERVICE,
            COMMAND_AUTH,
            huaweiTlv {
                bytes(0x01, challenge.copyOf(PROOF_SIZE))
                bytes(0x02, byteArrayOf(0, params.authVersion.toByte()) + clientNonce)
                if (lite) byte(0x03, params.authAlgo)
            },
            sealed = false,
        ).tlv()
        val expected = auth.response(proofKey, nonce).copyOf(PROOF_SIZE)
        if (!expected.contentEquals(answer.bytes(0x01))) {
            if (storedKey != null && lite) throw HuaweiPairingLostException()
            throw HuaweiPairingRefusedException(null, "the band's proof does not match")
        }
        var counter = 0L
        // Over Classic the plain handshake ends at the proof; HiChain Lite, and any band on BLE, bonds.
        if (lite || !link.classic) {
            val bond = link.request(
                SERVICE,
                COMMAND_BOND_PARAMS,
                huaweiTlv {
                    empty(0x01)
                    bytes(0x03, identity.serial)
                    byte(0x04, 2)
                    empty(0x05)
                    string(0x07, identity.address)
                    empty(0x09)
                },
                sealed = false,
            ).tlv()
            counter = bond.long(0x09) ?: 0L
            val bonded = bond.byte(0x01) == 1
            // A band that already holds this phone's key (the plain handshake only) is not sent it again.
            if (lite || !bonded) {
                val cipher = HuaweiSessionCipher(sessionKey, params.sealsWithGcm, params.randomIv, counter, random)
                val iv = cipher.nextIv()
                val wrapKey = if (lite) challenge.copyOfRange(PROOF_SIZE, PROOF_SIZE + HuaweiAuth.KEY_SIZE) else auth.bondKey(bandAddress)
                link.request(
                    SERVICE,
                    COMMAND_BOND,
                    huaweiTlv {
                        empty(0x01)
                        byte(0x03, 0)
                        bytes(0x05, identity.serial)
                        bytes(0x06, auth.wrapKey(sessionKey, wrapKey, iv))
                        bytes(0x07, iv)
                    },
                    sealed = false,
                )
                link.cipher = cipher
                return HuaweiSessionStart(params, sessionKey, paired = storedKey == null)
            }
        }
        link.cipher = HuaweiSessionCipher(sessionKey, params.sealsWithGcm, params.randomIv, counter, random)
        return HuaweiSessionStart(params, sessionKey, paired = storedKey == null)
    }

    /** The PIN the band hands over, opened with the secret its auth version shares. */
    private suspend fun pin(auth: HuaweiAuth): ByteArray {
        val answer = link.request(SERVICE, COMMAND_PIN, huaweiTlv { empty(0x01) }, sealed = false).tlv()
        val sealed = answer.bytes(0x01)
        val iv = answer.bytes(0x02)
        if (sealed == null || iv == null) throw HuaweiProtocolException("the band did not hand over its PIN")
        return auth.openPin(sealed, iv)
    }

    private companion object {
        const val SERVICE = 0x01
        const val COMMAND_BOND = 0x0E
        const val COMMAND_BOND_PARAMS = 0x0F
        const val COMMAND_AUTH = 0x13
        const val COMMAND_STATUS = 0x16
        const val COMMAND_PIN = 0x2C
        const val COMMAND_NEGOTIATE = 0x33

        /** What the negotiation answers for HiChain, in a band that does not name a type. */
        const val AUTH_HICHAIN = 0x0186A0

        /** A proof is the first half of a digest. */
        const val PROOF_SIZE = 32
    }
}

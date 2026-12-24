package tech.mmarca.openwatch.devices.huawei

/**
 * The radio as a test drives it: each session a fresh simulated Band 11, which remembers the
 * phones it paired with from one session to the next, as a real band does.
 */
class FakeHuaweiRadio(
    private val handshake: FakeHuaweiBand.Handshake = FakeHuaweiBand.Handshake.HICHAIN3,
) : HuaweiRadio {
    /** Whether the bonded band lists its serial channel. */
    var serialChannel = true

    /** The band is out of reach. */
    var unreachable = false

    /** What a dial throws in place of connecting, such as an exception of the platform's that nothing mapped. */
    var failure: Exception? = null

    /** The tokens the band holds, by the phone's id; cleared, it is a band reset. */
    val tokens = mutableMapOf<String, ByteArray>()

    var battery = 87
    var software = Band11.SOFTWARE

    /** Set up the next session's band before it answers. */
    var configure: (FakeHuaweiBand) -> Unit = {}

    /** Every session's band, in order, and the radio each was reached on. */
    val sessions = mutableListOf<Pair<FakeHuaweiBand, Boolean>>()

    override fun offersSerialChannel(address: String): Boolean = serialChannel

    override suspend fun <T> withHeldTransport(address: String, classic: Boolean, owner: String, body: suspend (HuaweiTransport) -> T): T? =
        withTransport(address, classic, owner, body)

    override suspend fun <T> withTransport(address: String, classic: Boolean, owner: String, body: suspend (HuaweiTransport) -> T): T {
        failure?.let { throw it }
        if (unreachable) throw HuaweiUnreachableException("away")
        val band = FakeHuaweiBand(handshake, classic = classic, address = address)
        band.tokens += tokens
        band.answerAsBand11(battery)
        band.commands[0x01 to 0x07] = {
            huaweiTlv {
                string(0x07, software)
                string(0x0A, Band11.MODEL)
                string(0x11, Band11.NAME)
            }
        }
        // A band with no day data to hand over, unless a test gives it some.
        band.commands[0x07 to 0x0A] = { huaweiTlv { child(0x81) { short(0x02, 0) } } }
        // No workouts.
        band.commands[0x17 to 0x07] = { huaweiTlv { child(0x81) { short(0x02, 0) } } }
        // And no files.
        band.serveFiles({ _, _ -> null })
        configure(band)
        sessions += band to classic
        try {
            return body(band)
        } finally {
            tokens.clear()
            tokens += band.tokens
        }
    }
}

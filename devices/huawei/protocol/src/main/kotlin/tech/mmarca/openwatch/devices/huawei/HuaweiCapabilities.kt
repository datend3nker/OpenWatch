package tech.mmarca.openwatch.devices.huawei

/**
 * What a band says it can do, which decides everything asked of it afterwards: the commands it
 * takes in each service, a long row of bits for the newer abilities, and which of its files
 * come over the newer file service.
 *
 * A band is asked once, when it is added and after its software changed, and the answer is kept
 * as text ([encode], [decode]) with the band's own state.
 */
public class HuaweiCapabilities(
    private val commands: Map<Int, Set<Int>>,
    private val expand: ByteArray,
    /** The band's files by service, a bit each: 2 sleep, 4 stress, 8 a workout's route. */
    public val fileBits: Int,
) {
    /** Whether the band takes [commandId] of [serviceId]. */
    public fun supports(serviceId: Int, commandId: Int): Boolean = commands[serviceId]?.contains(commandId) == true

    /** These abilities with [commandIds] of [serviceId] taken too: settings the wearer has sent though the band does not list them. */
    public fun plus(serviceId: Int, commandIds: Set<Int>): HuaweiCapabilities =
        if (commandIds.isEmpty()) this else HuaweiCapabilities(commands + (serviceId to commands[serviceId].orEmpty() + commandIds), expand, fileBits)

    /** Whether the band has the service at all. */
    public fun hasService(serviceId: Int): Boolean = serviceId in commands

    /** Bit [bit] of the newer abilities, counted from the lowest bit of the first byte. */
    public fun expands(bit: Int): Boolean {
        val index = bit / 8
        return index in expand.indices && (expand[index].toInt() shr (bit % 8)) and 1 == 1
    }

    /** Sleep comes as a file of the newer file service, not the older one's. */
    public val sleepOnFileService: Boolean get() = fileBits and 0x02 != 0

    public val stressOnFileService: Boolean get() = fileBits and 0x04 != 0

    public val routesOnFileService: Boolean get() = fileBits and 0x08 != 0

    /**
     * What the band offers, as one line for the family's log: each service with the commands it
     * takes, the newer abilities' bits that are set, and the file bits. The model's abilities,
     * nothing of the wearer's.
     */
    public fun summary(): String = buildString {
        append("services ")
        append(commands.toSortedMap().entries.joinToString(" ") { (service, ids) -> hex(service) + ":" + ids.sorted().joinToString(",", transform = ::hex) })
        append("; expand bits ")
        append((0 until expand.size * Byte.SIZE_BITS).filter(::expands).joinToString(" ").ifEmpty { "none" })
        append("; file bits ")
        append(hex(fileBits))
    }

    /** One line of text that [decode] reads back. */
    public fun encode(): String = buildString {
        append(VERSION)
        append('|')
        append(commands.toSortedMap().entries.joinToString(";") { (service, ids) -> hex(service) + ":" + ids.sorted().joinToString("", transform = ::hex) })
        append('|')
        append(expand.huaweiHex())
        append('|')
        append(hex(fileBits))
    }

    public companion object {
        private const val VERSION = "1"

        /** A band nothing is known of: it is asked for nothing that needs an ability. */
        public val NONE: HuaweiCapabilities = HuaweiCapabilities(emptyMap(), ByteArray(0), 0)

        /** What [encode] wrote, or null for text that is not that. */
        public fun decode(text: String): HuaweiCapabilities? {
            val parts = text.split('|')
            if (parts.size != 4 || parts[0] != VERSION) return null
            return try {
                val commands = parts[1].split(';').filter { it.isNotEmpty() }.associate { entry ->
                    val (service, ids) = entry.split(':', limit = 2)
                    service.toInt(16) to ids.huaweiHexBytes().map { it.toInt() and 0xFF }.toSet()
                }
                HuaweiCapabilities(commands, parts[2].huaweiHexBytes(), parts[3].toInt(16))
            } catch (malformed: RuntimeException) {
                null
            } catch (malformed: HuaweiProtocolException) {
                null
            }
        }

        private fun hex(value: Int): String = "%02X".format(value and 0xFF)
    }
}

/**
 * The services and commands a band is asked about. A band answers a flag for each command named,
 * in the order named, so the question is the key to the answer.
 *
 * The lists are the vendor's app's, with the commands this port uses and that list lacks added at
 * each service's end: a band is as ready to answer for those.
 */
public object HuaweiCommandTable {

    /** Every service asked about; service 1 is not asked for, as every band has it. */
    public val SERVICES: List<Int> = listOf(
        0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x12, 0x13, 0x14,
        0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B, 0x1D, 0x20, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x2A, 0x2B, 0x2D, 0x2E,
        0x30, 0x32, 0x33, 0x34, 0x35,
    )

    public val COMMANDS: Map<Int, List<Int>> = mapOf(
        0x01 to listOf(
            0x04, 0x07, 0x08, 0x09, 0x0A, 0x0D, 0x0E, 0x10, 0x11, 0x12, 0x13, 0x14, 0x1B, 0x1A, 0x1D, 0x21, 0x22, 0x23, 0x24,
            0x29, 0x2A, 0x2B, 0x32, 0x2E, 0x31, 0x30, 0x35, 0x36, 0x37, 0x2F,
        ) + listOf(0x05, 0x0B, 0x0C, 0x27, 0x3D, 0x3E, 0x3F),
        0x02 to listOf(0x01, 0x04, 0x05, 0x06, 0x07, 0x08) + listOf(0x02, 0x10),
        0x03 to listOf(0x01, 0x03, 0x04) + listOf(0x02),
        0x04 to listOf(0x01),
        0x05 to listOf(0x01),
        0x06 to listOf(0x01),
        0x07 to listOf(
            0x01, 0x03, 0x05, 0x07, 0x08, 0x09, 0x0A, 0x0E, 0x10, 0x13, 0x16, 0x15, 0x17, 0x18, 0x1B, 0x1C, 0x1D, 0x1E, 0x21,
            0x22, 0x23, 0x24, 0x25, 0x28, 0x29, 0x06, 0x1F,
        ) + listOf(0x02, 0x0B, 0x0C, 0x0D, 0x2A),
        0x08 to listOf(0x01, 0x02, 0x03) + listOf(0x04),
        0x09 to listOf(0x01, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F),
        0x0A to listOf(0x01, 0x09, 0x0A) + listOf(0x02, 0x03, 0x04, 0x06),
        0x0B to listOf(0x01, 0x03) + listOf(0x02),
        0x0C to listOf(0x01) + listOf(0x05),
        0x0D to listOf(0x01),
        0x0F to listOf(0x01, 0x03, 0x05, 0x06, 0x07, 0x08, 0x0A, 0x0B, 0x0C) + listOf(0x02, 0x04, 0x09),
        0x10 to listOf(0x01),
        0x11 to listOf(0x01),
        0x12 to listOf(0x01),
        0x13 to listOf(0x01),
        0x14 to listOf(0x01),
        0x15 to listOf(0x01),
        0x16 to listOf(0x01, 0x03, 0x07),
        0x17 to listOf(0x01, 0x04, 0x06, 0x07, 0x0B, 0x0C, 0x10, 0x12, 0x15, 0x17) + listOf(0x08, 0x0A, 0x0E, 0x14, 0x16),
        0x18 to listOf(0x01, 0x02, 0x04, 0x05, 0x06, 0x09) + listOf(0x03, 0x07),
        0x19 to listOf(0x01, 0x04) + listOf(0x02, 0x03),
        0x1A to listOf(0x01, 0x03, 0x07, 0x05, 0x06) + listOf(0x0A),
        0x1B to listOf(0x01, 0x0F, 0x19, 0x1A),
        0x1D to listOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A),
        0x20 to listOf(0x01, 0x02, 0x03, 0x04, 0x09, 0x0A),
        0x22 to listOf(0x01),
        0x23 to listOf(0x02, 0x0B) + listOf(0x10),
        0x24 to listOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C),
        0x25 to listOf(0x02, 0x04, 0x0E) + listOf(0x01, 0x03),
        0x26 to listOf(0x02, 0x03),
        0x27 to listOf(0x01, 0x0E) + listOf(0x02, 0x03, 0x05, 0x06),
        0x2A to listOf(0x01, 0x06) + listOf(0x03),
        0x2B to listOf(0x12),
        0x2D to listOf(0x01),
        0x2E to listOf(0x01, 0x02, 0x03),
        0x30 to listOf(0x01),
        0x32 to listOf(0x01) + listOf(0x05),
        0x33 to listOf(0x01, 0x02),
        0x34 to listOf(0x01),
        0x35 to listOf(0x03, 0x04),
    )
}

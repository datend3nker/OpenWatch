package tech.mmarca.openwatch.devices.omron

import tech.mmarca.openwatch.devices.core.ManufacturerDataFilter

/**
 * What an Omron monitor says of itself in its manufacturer data (company id
 * [OmronGatt.COMPANY_ID]), for the two layouts the secure-session monitors send: a format byte
 * (0x08 or 0x09), then a status byte. Its two low bits count the users a host has registered,
 * bit 2 says the clock was never set or was lost, bit 3 that the monitor is in pairing mode
 * (its display blinks `-P-`).
 *
 * Further on, a monitor with no user registered (as one this family paired stays) carries a
 * counter of its readings: byte 6 is the low byte of the newest reading's number, seen on an
 * X2+ Connect to go 2, 4 as its memory's newest went 2, 4 ([readingCounter]).
 * [newReadingFilters] listens for it to move.
 */
public data class OmronAdvertisement(
    val registeredUsers: Int,
    val clockInvalid: Boolean,
    val pairingMode: Boolean,
    /** The low byte of the newest reading's number, where the layout is the one seen to carry it; else null. */
    val readingCounter: Int? = null,
) {
    public companion object {
        private const val FORMAT_FIXED = 0x08
        private const val FORMAT_PER_USER = 0x09

        /** Where the fixed layout keeps the low byte of the newest reading's number. */
        private const val COUNTER_AT = 6

        /**
         * How many of the counter's low bits are listened to. Each takes a filter of the
         * Bluetooth chip's few, and four miss only a counter sixteen readings on, or a
         * multiple of it, with none heard in between: those wait for the next sync anyone runs.
         */
        private const val COUNTER_BITS = 4

        /**
         * What to listen for from the monitor at [address] to hear that its counter left
         * [counter]: its advertisement in the fixed layout, no user registered, with a bit of
         * the counter other than [counter]'s, a filter for each of the low bits. A filter can
         * only ask for bits to be equal, so "another count" is asked a bit at a time.
         */
        public fun newReadingFilters(address: String, counter: Int): List<ManufacturerDataFilter> =
            (0 until COUNTER_BITS).map { bit ->
                val data = ByteArray(COUNTER_AT + 1)
                val mask = ByteArray(COUNTER_AT + 1)
                data[0] = FORMAT_FIXED.toByte()
                mask[0] = 0xFF.toByte()
                // No user registered: the one case this layout was seen in.
                mask[1] = 0x03
                data[COUNTER_AT] = (counter.inv() and (1 shl bit)).toByte()
                mask[COUNTER_AT] = (1 shl bit).toByte()
                ManufacturerDataFilter(address, data, mask)
            }

        /** [data] as the scan hands it over, without the company id; null for another layout. */
        public fun parse(data: ByteArray?): OmronAdvertisement? {
            if (data == null || data.size < 2) return null
            val format = data[0].toInt() and 0xFF
            if (format != FORMAT_FIXED && format != FORMAT_PER_USER) return null
            val status = data[1].toInt() and 0xFF
            return OmronAdvertisement(
                registeredUsers = status and 0x03,
                clockInvalid = status and 0x04 != 0,
                pairingMode = status and 0x08 != 0,
                // The same advertisements newReadingFilters lets through, so what passes a filter has a counter.
                readingCounter = if (format == FORMAT_FIXED && status and 0x03 == 0 && data.size > COUNTER_AT) {
                    data[COUNTER_AT].toInt() and 0xFF
                } else {
                    null
                },
            )
        }
    }
}

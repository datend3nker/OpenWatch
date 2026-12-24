package tech.mmarca.openwatch.devices.huawei

/** One entry the simulated band keeps of a dictionary class: its span and its number values, sent as doubles or, [asFloats], as floats. */
public class FakeDictionaryEntry(
    public val startMillis: Long,
    public val endMillis: Long,
    public val numbers: Map<Int, Double>,
    public val asFloats: Boolean = false,
)

/**
 * Makes [this] band answer P2P as its file-sync app does: a ping with "listening" (unless not
 * [listening]), and a dictionary request with the entries of [entries] for the class asked from
 * the time asked on, at most [batch] of them a time. With [held], a batch is not sent but put
 * there, for the test to send when it likes: a band that takes its time. With [silentAfter], the
 * band sends that many batches of a class and then answers no more for it.
 */
public fun FakeHuaweiBand.answerDictionary(
    entries: Map<Int, List<FakeDictionaryEntry>>,
    batch: Int = 2,
    listening: Boolean = true,
    held: MutableList<() -> Unit>? = null,
    silentAfter: Int? = null,
) {
    val sent = HashMap<Int, Int>()
    commands[HuaweiP2P.SERVICE to HuaweiP2P.COMMAND] = { asked ->
        val message = HuaweiP2P.parse(asked)!!
        when (message.command) {
            HuaweiP2P.PING -> if (listening) push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, ack(message, HuaweiP2P.LISTENING))
            HuaweiP2P.DATA -> {
                push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, ack(message, HuaweiP2P.ACCEPTED))
                val request = HuaweiTlv.parse(message.data!!, 1)
                val dictionaryClass = request.int(0x02)!!
                val from = request.long(0x05)!!
                val batchEntries = entries[dictionaryClass].orEmpty().filter { it.startMillis >= from }.take(batch)
                val send = {
                    push(
                        HuaweiP2P.SERVICE,
                        HuaweiP2P.COMMAND,
                        huaweiTlv {
                            byte(0x01, HuaweiP2P.DATA)
                            short(0x02, 77)
                            string(0x03, message.destination)
                            string(0x04, message.source)
                            bytes(0x07, byteArrayOf(1) + answer(dictionaryClass, batchEntries).encode())
                        },
                    )
                }
                when {
                    silentAfter != null && sent.merge(dictionaryClass, 1, Int::plus)!! > silentAfter -> Unit
                    held != null -> held += send
                    else -> send()
                }
            }
        }
        null
    }
}

private fun ack(message: HuaweiP2PMessage, code: Int) = huaweiTlv {
    byte(0x01, HuaweiP2P.ACK)
    short(0x02, message.sequence)
    string(0x03, message.destination)
    string(0x04, message.source)
    int(0x08, code)
}

private fun answer(dictionaryClass: Int, entries: List<FakeDictionaryEntry>) = huaweiTlv {
    byte(0x01, 1)
    bytes(0x02, HuaweiDictionarySync.minimal(dictionaryClass))
    child(0x83) {
        for (entry in entries) {
            child(0x84) {
                long(0x05, entry.startMillis)
                long(0x06, entry.endMillis)
                child(0x87) {
                    for ((id, value) in entry.numbers) {
                        child(0x88) {
                            int(0x09, id)
                            if (entry.asFloats) int(0x0A, java.lang.Float.floatToIntBits(value.toFloat())) else long(0x0A, java.lang.Double.doubleToLongBits(value))
                        }
                    }
                }
            }
        }
    }
}

package tech.mmarca.openwatch.devices.omron

/** A radio with the simulated monitor on the other end; [failure] is a dial that does not land. */
class FakeOmronRadio(val monitor: FakeMonitor = FakeMonitor()) : OmronRadio {

    /** Each link: the address dialled and the owner it held the lease as. */
    val links = mutableListOf<Pair<String, String>>()

    var failure: Exception? = null

    override suspend fun <T> withTransport(address: String, owner: String, body: suspend (OmronTransport) -> T): T {
        failure?.let { throw it }
        links += address to owner
        return body(monitor)
    }
}

package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/**
 * Where the Wear OS sync keeps a watch's run dynamics, which no Health Connect type holds: the
 * app's table in `:core:data`, which OpenLink answers from. A minute stored again replaces itself.
 */
fun interface WearOsRunDynamicsRepository {
    suspend fun store(deviceId: String, minutes: List<WearLinkDynamicsMinute>)
}

package tech.mmarca.openwatch.data.repository.contract

import kotlinx.coroutines.flow.Flow
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/**
 * Where the Wear OS sync keeps a watch's run dynamics, which no Health Connect type holds: the
 * app's table in `:core:data`, which OpenLink answers from. A minute stored again replaces itself.
 */
fun interface WearOsRunDynamicsRepository {
    suspend fun store(deviceId: String, minutes: List<WearLinkDynamicsMinute>)
}

/** What the watch's panel reads of the run dynamics [WearOsRunDynamicsRepository] keeps. */
fun interface WearOsRunDynamicsSource {
    /** This watch's minutes of the runs that started at [sinceMillis] or later, in order. */
    fun observe(deviceId: String, sinceMillis: Long): Flow<List<WearLinkDynamicsMinute>>
}

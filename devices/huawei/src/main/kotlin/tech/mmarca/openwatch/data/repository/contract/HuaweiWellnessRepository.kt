package tech.mmarca.openwatch.data.repository.contract

import java.time.Instant
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample

/**
 * What a Huawei band measures that Health Connect has no type for, held in Room as its system
 * of record, by band. Thin over the DAO: no windowing or aggregation here. The app implements it.
 */
interface HuaweiWellnessRepository {

    /** Upserts a batch. The `(band, metric, start)` key makes a re-import idempotent. */
    suspend fun upsert(deviceId: String, samples: List<HuaweiWellnessSample>)

    /** [deviceId]'s samples of [metric] starting in `[from, to)`, oldest first. */
    suspend fun samplesBetween(deviceId: String, metric: HuaweiWellnessMetric, from: Instant, to: Instant): List<HuaweiWellnessSample>

    /** [deviceId]'s most recent sample of [metric], or null when none was synced. */
    suspend fun latest(deviceId: String, metric: HuaweiWellnessMetric): HuaweiWellnessSample?
}

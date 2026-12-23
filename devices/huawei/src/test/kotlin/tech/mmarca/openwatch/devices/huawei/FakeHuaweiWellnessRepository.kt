package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import tech.mmarca.openwatch.data.repository.contract.HuaweiWellnessRepository
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample

/** The band's own table in memory, keyed as Room keys it. */
class FakeHuaweiWellnessRepository : HuaweiWellnessRepository {
    val rows = linkedMapOf<Triple<String, HuaweiWellnessMetric, Instant>, HuaweiWellnessSample>()

    override suspend fun upsert(deviceId: String, samples: List<HuaweiWellnessSample>) {
        for (sample in samples) rows[Triple(deviceId, sample.metric, sample.start)] = sample
    }

    override suspend fun samplesBetween(deviceId: String, metric: HuaweiWellnessMetric, from: Instant, to: Instant): List<HuaweiWellnessSample> =
        rows.filterKeys { (id, kind, start) -> id == deviceId && kind == metric && start >= from && start < to }.values.sortedBy { it.start }

    override suspend fun latest(deviceId: String, metric: HuaweiWellnessMetric): HuaweiWellnessSample? =
        rows.filterKeys { (id, kind, _) -> id == deviceId && kind == metric }.values.maxByOrNull { it.start }

    fun of(metric: HuaweiWellnessMetric): List<Long> = rows.values.filter { it.metric == metric }.sortedBy { it.start }.map { it.value }
}

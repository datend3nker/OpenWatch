package tech.mmarca.openwatch.data.repository

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.local.huawei.HuaweiWellnessDao
import tech.mmarca.openwatch.data.local.huawei.HuaweiWellnessSampleEntity
import tech.mmarca.openwatch.data.repository.contract.HuaweiWellnessRepository
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample

@Singleton
class HuaweiWellnessRepositoryImpl @Inject constructor(
    private val dao: HuaweiWellnessDao,
) : HuaweiWellnessRepository {

    override suspend fun upsert(deviceId: String, samples: List<HuaweiWellnessSample>) {
        if (samples.isEmpty()) return
        dao.upsert(
            samples.map { sample ->
                HuaweiWellnessSampleEntity(
                    deviceId = deviceId,
                    metric = sample.metric.storageName,
                    timeMillis = sample.start.toEpochMilli(),
                    endMillis = sample.end.toEpochMilli(),
                    value = sample.value,
                )
            },
        )
    }

    override suspend fun samplesBetween(deviceId: String, metric: HuaweiWellnessMetric, from: Instant, to: Instant): List<HuaweiWellnessSample> =
        dao.samplesBetween(deviceId, metric.storageName, from.toEpochMilli(), to.toEpochMilli()).map { it.toSample(metric) }

    override suspend fun latest(deviceId: String, metric: HuaweiWellnessMetric): HuaweiWellnessSample? =
        dao.latest(deviceId, metric.storageName)?.toSample(metric)

    private fun HuaweiWellnessSampleEntity.toSample(metric: HuaweiWellnessMetric) =
        HuaweiWellnessSample(metric, Instant.ofEpochMilli(timeMillis), Instant.ofEpochMilli(endMillis), value)
}

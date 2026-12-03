package tech.mmarca.openwatch.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsDao
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsMinuteEntity
import tech.mmarca.openwatch.data.repository.contract.WearOsRunDynamicsRepository
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/** A watch's run dynamics in `run_dynamics_minutes`, as the link carries them; a minute stored again replaces its row. */
@Singleton
class WearOsRunDynamicsRepositoryImpl @Inject constructor(
    private val dao: RunDynamicsDao,
) : WearOsRunDynamicsRepository {

    override suspend fun store(deviceId: String, minutes: List<WearLinkDynamicsMinute>) {
        if (minutes.isEmpty()) return
        dao.upsert(
            minutes.map {
                RunDynamicsMinuteEntity(
                    deviceId = deviceId,
                    minuteMillis = it.epochMillis,
                    workoutStartMillis = it.workoutStartMillis,
                    steps = it.steps,
                    cadence10 = it.cadence10,
                    stepCv10 = it.stepCv10,
                    contact10 = it.contact10,
                    flight10 = it.flight10,
                    impact100 = it.impact100,
                    swing10 = it.swing10,
                    tilt10 = it.tilt10,
                    impactAsymmetry10 = it.impactAsymmetry10,
                    contactAsymmetry10 = it.contactAsymmetry10,
                )
            },
        )
    }
}

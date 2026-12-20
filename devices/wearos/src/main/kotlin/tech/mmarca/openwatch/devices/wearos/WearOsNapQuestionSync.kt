package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.devices.core.naps.NapCandidateStore
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions

/**
 * Hands the watch the nap questions still open ([NapCandidateStore.open], at most [WearLinkNapQuestions.MAX_QUESTIONS], oldest
 * first) after each sync, so it can ask them in the morning prompt; an empty list takes the watch's questions away when they
 * were answered elsewhere. Only a watch that announced `nq` is sent them. A failed push is skipped and never fails the sync.
 */
internal class WearOsNapQuestionSync(
    private val nodePort: WearOsNodePort,
    private val store: NapCandidateStore,
    private val clock: () -> Instant,
) {

    suspend fun sync(device: BleSensorDevice, retry: WearOsLinkRetry) {
        val questions = questions(store, clock(), device.id)
        val sent = try {
            retry.run { nodePort.pushNapQuestions(device.address, device.bluetoothName, questions) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("nap questions: not sent: ${error.javaClass.simpleName}")
            return
        }
        if (sent) WearOsLog.log("nap questions: ${questions.size} sent")
    }

    companion object {
        /** The open candidates as questions, whole minutes: the span from the minute the nap began to the minute it ended. */
        fun questions(store: NapCandidateStore, now: Instant, deviceId: String): List<WearLinkNapQuestions.Question> =
            store.open(now, deviceId).take(WearLinkNapQuestions.MAX_QUESTIONS).map {
                WearLinkNapQuestions.Question(it.from.epochSecond / SECONDS_PER_MINUTE, it.to.epochSecond / SECONDS_PER_MINUTE)
            }.filter { it.minutes > 0 }

        private const val SECONDS_PER_MINUTE = 60L
    }
}

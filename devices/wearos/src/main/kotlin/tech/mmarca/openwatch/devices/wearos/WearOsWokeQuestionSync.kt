package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.devices.alarm.AlarmClockSample
import tech.mmarca.openwatch.devices.core.woke.WokeQuestionStore
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion

/**
 * The phone's half of "Did you wake up by yourself?" in a Wear OS watch's sync: it notes the wake-up of each night the
 * sleep sync estimated ([note]), takes the watch's own answers ([answered], `wokeanswer`, the same store the phone's card and
 * notification answer into, so a night is answered once wherever it is), settles a night without asking when an alarm clock
 * clearly rang at the wake-up ([WearLinkWokeQuestion.alarmProof]: the only case a question is skipped), and hands the
 * watch the days answered on the phone ([sync], `woke_answered`, a watch that announced `wq`), so it does not ask them.
 * A failed push is skipped and never fails the sync.
 */
internal class WearOsWokeQuestionSync(
    private val nodePort: WearOsNodePort,
    private val store: WokeQuestionStore,
    private val alarmLooks: () -> List<AlarmClockSample>,
    private val zone: () -> ZoneId,
    private val clock: () -> Instant,
) {

    /** The wake-up of an estimated night, at [wake]; an alarm that clearly rang then answers it. */
    fun note(wake: Instant) {
        val now = clock().toEpochMilli()
        store.noteWake(wake.toEpochMilli(), now, zone())
        val entry = store.entries.value.lastOrNull { it.wakeMillis == wake.toEpochMilli() } ?: return
        if (entry.answer != null) return
        val proven = WearLinkWokeQuestion.alarmProof(entry.wakeMillis, alarmLooks().map { it.sampledAtMillis to it.setForMillis })
        if (proven && store.answer(entry.wakeMillis, natural = false, automatic = true, atMillis = now, zone = zone())) {
            WearOsLog.log("woke question: settled by the alarm clock, not asked")
        }
    }

    /** The wearer's answer on the watch to the wake-up at [answer]'s minute. */
    fun answered(answer: WearLinkWokeQuestion.Answer, answeredAtMillis: Long) {
        store.answer(answer.wakeMillis, answer.natural, answer.automatic, answeredAtMillis, zone())
    }

    suspend fun sync(device: BleSensorDevice, retry: WearOsLinkRetry) {
        store.refresh(clock().toEpochMilli())
        val days = store.answeredDays()
        val sent = try {
            retry.run { nodePort.pushWokeAnswered(device.address, device.bluetoothName, days) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("woke question: not sent: ${error.javaClass.simpleName}")
            return
        }
        if (sent) WearOsLog.log("woke question: ${days.size} answered day(s) sent")
    }
}

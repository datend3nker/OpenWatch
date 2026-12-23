package tech.mmarca.openwatch.devices.huawei

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner

/** How sending songs ended. */
enum class HuaweiMusicSend { SENT, NOT_SUPPORTED, FULL, REFUSED }

/**
 * Songs sent to a watch with music of its own ([HuaweiMusicUpload]), one after another over a
 * session of their own. Each is checked first against the formats the watch plays and the songs it
 * keeps. Only counts and how it ended reach the log, never a song's name.
 */
@Singleton
class HuaweiMusicService @Inject constructor(
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val sessions: HuaweiSessions,
) {
    private val log = HuaweiLog

    fun available(deviceId: String): Boolean = HuaweiMusicUpload.available(store.capabilities(deviceId))

    /** Sends [tracks]; [onProgress] hears which (from 0) and the percent of it sent. Throws where the watch cannot be reached. */
    suspend fun send(deviceId: String, tracks: List<HuaweiMusicTrack>, onProgress: (Int, Int) -> Unit = { _, _ -> }): HuaweiMusicSend {
        val device = registry.devices.firstOrNull { it.id == deviceId } ?: throw HuaweiNotPairedException()
        val outcome = sessions.open(device, RadioLeaseOwner.SETTINGS) { link ->
            val music = HuaweiMusicUpload(link)
            val space = music.space()
            val count = space.count
            val most = space.maxCount
            when {
                space.formats.isNotEmpty() && tracks.any { it.extension !in space.formats } -> HuaweiMusicSend.NOT_SUPPORTED
                count != null && most != null && count + tracks.size > most -> HuaweiMusicSend.FULL
                else -> try {
                    tracks.forEachIndexed { index, track -> music.send(track) { percent -> onProgress(index, percent) } }
                    HuaweiMusicSend.SENT
                } catch (_: HuaweiUploadRefusedException) {
                    HuaweiMusicSend.REFUSED
                }
            }
        }
        log.log("music: ${tracks.size} song(s), ${outcome.name.lowercase(Locale.ROOT)}")
        return outcome
    }
}

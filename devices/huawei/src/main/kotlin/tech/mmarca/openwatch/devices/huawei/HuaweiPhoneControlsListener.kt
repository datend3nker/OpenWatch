package tech.mmarca.openwatch.devices.huawei

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import tech.mmarca.openwatch.devices.core.findphone.FindPhoneRinger
import tech.mmarca.openwatch.devices.media.PhoneMediaCommand
import tech.mmarca.openwatch.devices.media.PhoneMediaSource
import tech.mmarca.openwatch.devices.media.PhoneMediaState
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The band's own screens that act on the phone: its music screen, told what plays when it opens,
 * after each button (play, pause, the previous and next track, the volume) or volume its crown
 * sets, and each time the phone's player or volume changes while the link is held; and its
 * finding the phone, which rings it.
 */
@Singleton
class HuaweiPhoneControlsListener @Inject constructor(
    private val media: PhoneMediaSource,
    private val ringer: FindPhoneRinger,
) : HuaweiBandListener {

    private val log = HuaweiLog

    override fun handles(packet: HuaweiPacket): Boolean =
        packet.isOf(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_OPENED) ||
            packet.isOf(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_BUTTON) ||
            packet.isOf(HuaweiPhoneControls.FIND_PHONE, HuaweiPhoneControls.FIND_PHONE_ASKED)

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        if (packet.serviceId == HuaweiPhoneControls.FIND_PHONE) {
            if (HuaweiPhoneControls.findPhone(packet.tlv())) ringer.start(RING_SECONDS) else ringer.stop()
            return
        }
        when (packet.commandId) {
            HuaweiPhoneControls.MUSIC_OPENED -> {
                link.send(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_OPENED, HuaweiPhoneControls.ok())
                sendInfo(link, media.takeIf { it.hasAccess() }?.current())
            }
            HuaweiPhoneControls.MUSIC_BUTTON -> {
                val body = packet.tlv()
                val command = when (HuaweiPhoneControls.button(body)) {
                    HuaweiMusicButton.PLAY -> PhoneMediaCommand.PLAY
                    HuaweiMusicButton.PAUSE -> PhoneMediaCommand.PAUSE
                    HuaweiMusicButton.PREVIOUS -> PhoneMediaCommand.PREVIOUS
                    HuaweiMusicButton.NEXT -> PhoneMediaCommand.NEXT
                    HuaweiMusicButton.VOLUME_UP -> PhoneMediaCommand.VOLUME_UP
                    HuaweiMusicButton.VOLUME_DOWN -> PhoneMediaCommand.VOLUME_DOWN
                    HuaweiMusicButton.LEFT_SCREEN, null -> null
                }
                // A crown sets the volume itself, with no button. The music screen left, or a
                // button this does not know, with no volume: not answered, as the band then
                // answers the answer.
                val volume = HuaweiPhoneControls.volume(body)
                if (command == null && volume == null) return
                link.send(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_BUTTON, HuaweiPhoneControls.ok())
                command?.let(media::perform)
                volume?.let(media::setVolume)
                log.log("music: ${command?.name?.lowercase(Locale.ROOT) ?: "volume set"}")
                // While the link is held the player's change reaches the band by itself; this is for a band that asks before that.
                delay(SETTLE_MILLIS)
                sendInfo(link, media.takeIf { it.hasAccess() }?.current())
            }
        }
    }

    /**
     * Keeps the band's music screen up to date while the link is held, as the vendor's app does:
     * the track, whether it plays and the volume, each time one changes on the phone. Nothing is
     * sent until the player is followed (notification access), nor twice the same.
     */
    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        if (!media.hasAccess()) return
        val owner = "$MEDIA_OWNER${device.id}"
        val changes = Channel<PhoneMediaState?>(Channel.CONFLATED)
        if (!media.start(owner) { changes.trySend(it) }) return
        try {
            var sent: HuaweiMusicState? = null
            for (state in changes) {
                val music = music(state)
                if (sent != null && music.sameAs(sent)) continue
                sendInfo(link, state)
                sent = music
            }
        } finally {
            media.stop(owner)
        }
    }

    private suspend fun sendInfo(link: HuaweiLink, state: PhoneMediaState?) {
        link.send(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_INFO, HuaweiPhoneControls.info(music(state)))
    }

    /** What the band's screen shows: the volume in the phone's own steps, which the band sends back as they are. */
    private fun music(state: PhoneMediaState?): HuaweiMusicState {
        val max = state?.volumeMax ?: VOLUME_STEPS
        val level = state?.volumeLevel ?: ((state?.volume ?: 0f) * max).toInt()
        return HuaweiMusicState(
            artist = state?.artist,
            title = state?.title,
            playing = state?.playing == true,
            maxVolume = max,
            volume = level.coerceIn(0, max),
        )
    }

    private fun HuaweiMusicState.sameAs(other: HuaweiMusicState): Boolean =
        artist == other.artist && title == other.title && playing == other.playing && maxVolume == other.maxVolume && volume == other.volume

    private companion object {
        const val RING_SECONDS = 60
        const val SETTLE_MILLIS = 150L

        /** The volume's steps where the phone's cannot be read. */
        const val VOLUME_STEPS = 15
        const val MEDIA_OWNER = "huawei:"
    }
}

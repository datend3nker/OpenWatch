package tech.mmarca.openwatch.devices.huawei

/** A button the band's music screen sends. */
public enum class HuaweiMusicButton { PLAY, PAUSE, PREVIOUS, NEXT, VOLUME_UP, VOLUME_DOWN, LEFT_SCREEN }

/** What the band's music screen shows. */
public class HuaweiMusicState(
    public val artist: String?,
    public val title: String?,
    public val playing: Boolean,
    public val maxVolume: Int,
    public val volume: Int,
)

/**
 * What a band's own screens ask of the phone: its music screen (opened, a button pressed) over
 * service 0x25, and finding the phone over service 0x0B. Each is answered with the result code
 * the band waits for, and the music screen with what plays.
 */
public object HuaweiPhoneControls {
    public const val MUSIC: Int = 0x25
    public const val MUSIC_OPENED: Int = 0x01
    public const val MUSIC_INFO: Int = 0x02
    public const val MUSIC_BUTTON: Int = 0x03
    public const val FIND_PHONE: Int = 0x0B
    public const val FIND_PHONE_ASKED: Int = 0x01

    private const val RESULT_OK = 0x186A0

    /** The answer the band waits for, the result "done". */
    public fun ok(): HuaweiTlv = huaweiTlv { int(0x7F, RESULT_OK) }

    /** The button pressed, or null for one this does not know. */
    public fun button(body: HuaweiTlv): HuaweiMusicButton? {
        val raw = body.bytes(0x01)?.lastOrNull()?.toInt() ?: return null
        return when (raw) {
            1 -> HuaweiMusicButton.PLAY
            2 -> HuaweiMusicButton.PAUSE
            3 -> HuaweiMusicButton.PREVIOUS
            4 -> HuaweiMusicButton.NEXT
            5 -> HuaweiMusicButton.VOLUME_UP
            6 -> HuaweiMusicButton.VOLUME_DOWN
            64, 100 -> HuaweiMusicButton.LEFT_SCREEN
            else -> null
        }
    }

    /**
     * The volume the band's music screen set, in the steps the phone last told it
     * ([HuaweiMusicState.maxVolume]); null where the message carries none, as for a button. A
     * band with a crown sends this in place of the volume buttons.
     */
    public fun volume(body: HuaweiTlv): Int? = body.bytes(0x02)?.lastOrNull()?.toInt()?.and(0xFF)

    /** What plays, as the band's music screen takes it: its state as Android's playback states number them. */
    public fun info(state: HuaweiMusicState): HuaweiTlv = huaweiTlv {
        string(0x01, state.artist.orEmpty())
        string(0x02, state.title.orEmpty())
        byte(0x03, if (state.playing) PLAYING else PAUSED)
        byte(0x04, state.maxVolume)
        byte(0x05, state.volume)
    }

    /** Whether the band asks the phone to ring (true) or to stop (false). */
    public fun findPhone(body: HuaweiTlv): Boolean = body.bool(0x01) ?: true

    private const val PLAYING = 3
    private const val PAUSED = 2
}

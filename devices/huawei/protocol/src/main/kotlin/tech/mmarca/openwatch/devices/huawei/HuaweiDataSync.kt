package tech.mmarca.openwatch.devices.huawei

/** One setting a DataSync config message carries: its number, what to do with it, and its value where it has one. */
public class HuaweiDataSyncConfig(public val id: Int, public val action: Int, public val data: ByteArray? = null)

/**
 * Service 0x37, DataSync: the vendor's newer channel between an app on the phone and one on the
 * band, each named, that carries settings by number. Expand bit [CONFIG_BIT] says a band takes
 * its config messages. A band answers on the same command, from its app to the phone's.
 */
public object HuaweiDataSync {
    public const val SERVICE: Int = 0x37
    public const val CONFIG: Int = 0x01
    public const val CONFIG_BIT: Int = 83

    private const val REPLY_OK = 100_000

    /** A config message from [source] on the phone to [destination] on the band. */
    public fun config(source: String, destination: String, configs: List<HuaweiDataSyncConfig>): HuaweiTlv = huaweiTlv {
        string(0x01, source)
        string(0x02, destination)
        child(0x83) {
            for (config in configs) {
                child(0x84) {
                    int(0x05, config.id)
                    byte(0x06, config.action)
                    config.data?.let { bytes(0x07, it) }
                }
            }
        }
    }

    /** The app on the band a config message comes from. */
    public fun sender(body: HuaweiTlv): String? = body.string(0x01)

    /** The settings a config message from the band carries; none where it reports a failure. */
    public fun configs(body: HuaweiTlv): List<HuaweiDataSyncConfig> {
        if ((body.int(0x7F) ?: REPLY_OK) != REPLY_OK) return emptyList()
        return body.child(0x83)?.children(0x84).orEmpty().mapNotNull { entry ->
            val id = entry.int(0x05) ?: return@mapNotNull null
            HuaweiDataSyncConfig(id, entry.byte(0x06) ?: 0, entry.bytes(0x07))
        }
    }
}

/**
 * Finding the band from the phone: it vibrates (and rings, where it has a speaker) until the
 * phone stops it or the wearer does on the band. A DataSync setting between the phone's
 * find-device app and the band's, where the band has the ability ([ABILITY_BIT]).
 */
public object HuaweiFindBand {
    public const val ABILITY_BIT: Int = 79
    public const val CONFIG_ID: Int = 900_100_002

    /** The band's app, which answers from this name. */
    public const val BAND_APP: String = "findDevice"
    private const val PHONE_APP = "hw.unitedevice.finddevice"

    private const val START = 2
    private const val STOP = 1

    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.expands(ABILITY_BIT) && capabilities.expands(HuaweiDataSync.CONFIG_BIT)

    /** Starts the band's alert, or stops it. */
    public fun alert(on: Boolean): HuaweiTlv =
        HuaweiDataSync.config(PHONE_APP, BAND_APP, listOf(HuaweiDataSyncConfig(CONFIG_ID, if (on) START else STOP)))

    /** What the band's find-device app says in [body], if it is about finding: its action. */
    public fun bandSays(body: HuaweiTlv): Int? =
        if (HuaweiDataSync.sender(body) != BAND_APP) null else HuaweiDataSync.configs(body).firstOrNull { it.id == CONFIG_ID }?.action
}

/**
 * The band's check for a newer feature file from the vendor's cloud (which health features a
 * region has): it asks every 15 seconds until answered. The answer is the one the vendor's app
 * gives when the band is up to date, as there is never a newer file here.
 */
public object HuaweiFeatureConfigCheck {
    public const val CONFIG_ID: Int = 900_100_007
    private const val BAND_APP = "featureManager"
    private const val PHONE_APP = "hw.unitedevice.configManager"
    private const val QUERY = 2
    private val UP_TO_DATE = "00".toByteArray(Charsets.US_ASCII)

    /** Whether [packet] is the band asking. */
    public fun isAsked(packet: HuaweiPacket): Boolean =
        packet.isOf(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG) &&
            HuaweiDataSync.sender(packet.tlv()) == BAND_APP &&
            HuaweiDataSync.configs(packet.tlv()).any { it.id == CONFIG_ID && it.action == QUERY }

    /** The answer: up to date. */
    public fun upToDate(): HuaweiTlv =
        HuaweiDataSync.config(PHONE_APP, BAND_APP, listOf(HuaweiDataSyncConfig(CONFIG_ID, QUERY, UP_TO_DATE)))
}

/**
 * A blind experiment (#190): the band's home app — the one that draws the "connect to Huawei
 * Health" card on a GT4 — sends config messages over DataSync that no app on the phone answers.
 * The vendor's Huawei Health would answer. This acknowledges each, echoing its number and action,
 * as [PHONE_APP] (the phone's Huawei Health package), to test whether an answer stops the card.
 * It carries nothing of the phone's own. Which source the band expects, and whether a mirror is
 * the right shape, is a guess until a capture of a band beside the vendor's app settles it.
 */
public object HuaweiWatchHomeConfig {
    public const val BAND_APP: String = "com.huawei.watch.home"
    private const val PHONE_APP: String = "com.huawei.health"

    /** Whether [packet] is the band's home app sending a config over DataSync. */
    public fun isAsked(packet: HuaweiPacket): Boolean =
        packet.isOf(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG) &&
            HuaweiDataSync.sender(packet.tlv()) == BAND_APP &&
            HuaweiDataSync.configs(packet.tlv()).isNotEmpty()

    /** Acknowledges each setting the home app sent, by its number and action. */
    public fun acknowledge(packet: HuaweiPacket): HuaweiTlv =
        HuaweiDataSync.config(PHONE_APP, BAND_APP, HuaweiDataSync.configs(packet.tlv()).map { HuaweiDataSyncConfig(it.id, it.action) })
}

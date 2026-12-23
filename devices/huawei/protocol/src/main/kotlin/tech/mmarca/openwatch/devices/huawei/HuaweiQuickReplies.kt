package tech.mmarca.openwatch.devices.huawei

/**
 * The replies a band offers for answering a message, which the phone sets (newer abilities' bit
 * [BIT]), over P2P from its quick-reply module to the band's home app: first a connect, which
 * the band answers and which clears the band's list, then the list itself. As Huawei Health 17
 * sends both at each connection (a capture of 2026-12-20, its own list of six short replies).
 */
public object HuaweiQuickReplies {
    public const val MODULE: String = "hw.unitedevice.smsquick"
    public const val BAND_APP: String = "com.huawei.watch.home"
    public const val LOCAL_FINGERPRINT: String = "UniteDeviceManagement"
    public const val BAND_FINGERPRINT: String = "603AC6A57E2023E00C9C93BB539CA653DF3003EBA4E92EA1904BA4AAA5D938F0"
    public const val BIT: Int = 82

    /** The most replies sent, and the most characters a reply keeps. */
    public const val MAX: Int = 10
    public const val MAX_LENGTH: Int = 64

    private const val CONNECT = 7003
    private const val UPDATE = 7002

    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.expands(BIT) && capabilities.supports(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND)

    public fun connect(): ByteArray = huaweiTlv { int(0x01, CONNECT) }.encode()

    /** [replies] as the band takes them, each in its own entry. */
    public fun update(replies: List<String>): ByteArray = huaweiTlv {
        int(0x01, UPDATE)
        child(0x82) { for (reply in replies) child(0x83) { string(0x04, reply) } }
    }.encode()

    /** The replies of [text], one a line: blank lines left out, at most [MAX], each cut at [MAX_LENGTH] characters. */
    public fun replies(text: String): List<String> =
        text.lines().map(String::trim).filter(String::isNotEmpty).take(MAX).map { it.take(MAX_LENGTH) }
}

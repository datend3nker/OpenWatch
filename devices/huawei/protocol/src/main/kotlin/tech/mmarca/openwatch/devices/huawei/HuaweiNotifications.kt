package tech.mmarca.openwatch.devices.huawei

/** The kind of notification a band draws: each has its own icon and, for a call, its own buttons. */
public enum class HuaweiNotificationType(public val code: Int) {
    CALL(0x01),
    SMS(0x02),

    /** Takes down the call the band shows. */
    STOP_CALL(0x0C),
    MISSED_CALL(0x0E),
    EMAIL(0x0F),
    GENERIC(0x7F),
}

/** One notification as a band is sent it. */
public class HuaweiNotification(
    /** The message's number, which wraps at 256: the band keeps a few. */
    public val messageId: Int,
    public val type: HuaweiNotificationType,
    public val title: String?,
    public val sender: String?,
    public val text: String?,
    /** The posting app's package. */
    public val packageName: String?,
    /** What a reply or a removal names it by, both ways. */
    public val key: String,
    public val notificationId: Int,
    /** Whether the wearer can reply on the band. */
    public val replyable: Boolean,
    /** For a call: the caller's number, which some bands show apart. */
    public val number: String? = null,
)

/** What the band can do with notifications, as it said. */
public class HuaweiNotificationTerms(
    /** The most characters of text the band shows. */
    public val maxText: Int,
    /** The encoding the band takes text in. */
    public val textFormat: Int,
    /** Whether a call's number is shown apart from its name. */
    public val showsNumber: Boolean,
    /** Whether a notification's title is shown; where it is not, the title leads the text. */
    public val showsTitle: Boolean = true,
) {
    public companion object {
        /** What is assumed of a band that does not say. */
        public val DEFAULT: HuaweiNotificationTerms = HuaweiNotificationTerms(maxText = 200, textFormat = 2, showsNumber = false)
    }
}

/**
 * Service 2, notifications: a notification sent (its kind, its texts, its app, and the keys a
 * reply or a removal comes back with), one taken down, and the band's answers: a reply typed or
 * picked on the band. Service 4 carries the band's call buttons.
 */
public class HuaweiNotifications(private val link: HuaweiLink, private val capabilities: HuaweiCapabilities) {

    /** What the band can show, asked where the band has the question. */
    public suspend fun terms(): HuaweiNotificationTerms {
        if (!capabilities.supports(SERVICE, CONSTRAINTS)) return HuaweiNotificationTerms.DEFAULT
        return terms(link.request(SERVICE, CONSTRAINTS, huaweiTlv { empty(0x01) }).tlv())
    }

    public suspend fun send(notification: HuaweiNotification, terms: HuaweiNotificationTerms) {
        link.send(SERVICE, SEND, body(notification, terms, capabilities))
    }

    /** Takes a notification off the band, where it can take one off on its own. */
    public suspend fun remove(notification: HuaweiNotification) {
        if (!removesSingle(capabilities)) return
        link.send(
            SERVICE,
            REMOVE,
            huaweiTlv {
                byte(0x01, notification.type.code)
                string(0x02, notification.packageName.orEmpty())
                string(0x03, notification.key)
                int(0x04, notification.notificationId)
                string(0x05, "")
            },
        )
    }

    /** Acknowledges a reply the band sent. */
    public suspend fun acknowledgeReply() {
        link.send(SERVICE, REPLY, huaweiTlv { byte(0x07, REPLY_TAKEN) })
    }

    public companion object {
        public const val SERVICE: Int = 0x02
        public const val SEND: Int = 0x01
        public const val CONSTRAINTS: Int = 0x02
        public const val REMOVE: Int = 0x06
        public const val REPLY: Int = 0x10

        /** The band's call buttons. */
        public const val CALL_SERVICE: Int = 0x04
        public const val CALL_ACTION: Int = 0x01

        private const val MIN_TEXT = 16
        private const val ELLIPSIS = "…"
        private const val REPLY_TAKEN = 0xFF
        private const val TEXT = 0x01
        private const val SENDER = 0x02
        private const val TITLE = 0x03
        private const val NUMBER = 0x07

        /** Whether a band with [capabilities] takes one notification off on its own, by its key. */
        public fun removesSingle(capabilities: HuaweiCapabilities): Boolean = capabilities.expands(94) || capabilities.expands(120)

        /**
         * The band's [answer] about what it shows: an entry for each kind of text it has, with the
         * most characters it takes (a Band 11 lists text, sender, title, number and two more). A
         * band that lists texts but no title shows none.
         */
        internal fun terms(answer: HuaweiTlv): HuaweiNotificationTerms {
            val entries = answer.child(0x81)?.child(0x82)?.child(0x90)?.children(0x91).orEmpty()
            val kinds = entries.mapNotNull { it.byte(0x12) }
            val maxText = entries.firstOrNull { it.byte(0x12) == TEXT }?.int(0x14)?.takeIf { it > MIN_TEXT }
            return HuaweiNotificationTerms(
                maxText = maxText ?: HuaweiNotificationTerms.DEFAULT.maxText,
                textFormat = HuaweiNotificationTerms.DEFAULT.textFormat,
                showsNumber = NUMBER in kinds,
                showsTitle = kinds.isEmpty() || TITLE in kinds,
            )
        }

        internal fun body(notification: HuaweiNotification, terms: HuaweiNotificationTerms, capabilities: HuaweiCapabilities): HuaweiTlv = huaweiTlv {
            short(0x01, notification.messageId and 0xFF)
            byte(0x02, notification.type.code)
            bool(0x03, true)
            if (notification.type == HuaweiNotificationType.STOP_CALL) {
                // One empty text and nothing of the call's own. With the call's key
                // and id, a band that repeats a notification sent again under its key (bit 94) took it for the
                // call once more, and went on vibrating after the call ended (a Band 9 and a Band 11 did).
                child(0x84) { child(0x8C) { child(0x8D) { byte(0x0E, TEXT); byte(0x0F, terms.textFormat) } } }
                return@huaweiTlv
            }
            val texts = buildList {
                if (notification.type == HuaweiNotificationType.CALL) {
                    add(TEXT to (notification.sender ?: notification.title))
                    if (terms.showsNumber) add(NUMBER to notification.number)
                } else {
                    add(TITLE to notification.title)
                    add(SENDER to notification.sender)
                    add(TEXT to textOf(notification, terms)?.let { cut(it, terms.maxText) })
                }
            }
            child(0x84) {
                child(0x8C) {
                    for ((kind, value) in texts) {
                        child(0x8D) {
                            byte(0x0E, kind)
                            byte(0x0F, terms.textFormat)
                            if (!value.isNullOrEmpty()) string(0x10, value)
                        }
                    }
                }
            }
            notification.packageName?.let { string(0x11, it.take(MAX_PACKAGE)) }
            if (notification.type == HuaweiNotificationType.CALL) return@huaweiTlv
            if (capabilities.expands(89)) string(0x18, if (notification.replyable) notification.key else "")
            if (capabilities.expands(77)) int(0x15, (System.currentTimeMillis() / 1000).toInt())
            if (removesSingle(capabilities)) {
                string(0x19, notification.key)
                int(0x1A, notification.notificationId)
                string(0x1B, "")
            }
        }

        /** [text] cut to [max] characters, the cut marked, never inside a pair of surrogates. */
        /** The text, led by the title on a band that shows none (as a calendar reminder's event name, its text being the time). */
        private fun textOf(notification: HuaweiNotification, terms: HuaweiNotificationTerms): String? {
            val title = notification.title?.takeIf { !terms.showsTitle && it.isNotBlank() && it != notification.sender } ?: return notification.text
            val text = notification.text
            return when {
                text.isNullOrBlank() -> title
                text.startsWith(title) -> text
                else -> "$title\n$text"
            }
        }

        internal fun cut(text: String, max: Int): String {
            if (text.length <= max) return text
            var end = max - ELLIPSIS.length
            if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
            return text.substring(0, end.coerceAtLeast(0)) + ELLIPSIS
        }

        private const val MAX_PACKAGE = 127

        /** A reply the band sent: the key of the notification it answers and the text, or null for one that does not read. */
        public fun reply(body: HuaweiTlv): Pair<String, String>? {
            val key = body.string(0x04) ?: return null
            val bytes = body.bytes(0x06) ?: return null
            val text = if (body.int(0x02) == UTF16) String(bytes, Charsets.UTF_16) else String(bytes, Charsets.UTF_8)
            return key to text
        }

        /** The band's call button: true to answer, false to decline, null for another. */
        public fun callAnswer(body: HuaweiTlv): Boolean? = when (body.byte(0x01)) {
            2 -> true
            1 -> false
            else -> null
        }

        private const val UTF16 = 3
    }
}

package tech.mmarca.openwatch.wearlink

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Base64

/**
 * The watch's settings as the watch describes them: `GET_SETS`, asked by the phone to draw the
 * watch's settings without knowing any of them. The watch decides which settings the phone
 * shows, in which area and order, their words in the watch's language, what each does (its
 * info) and what holds now (its note), and how each is changed; the phone draws what it is sent
 * and changes a setting with `SET_PREF <key> <value>`, which the watch checks as before. A new
 * setting is the watch's change alone. Only a watch that announces [CAPABILITY] (`ds`) is asked;
 * added without a version bump.
 *
 * The reply is attribute lines, each `SETS <key> <attribute> <argument...>`, then
 * `END <count> <more>`, as `GET_HW`'s. A setting's lines need not stand together; the settings
 * keep the order of their first line.
 *
 * - `K <kind>`: how it is changed: `switch`, `choice` or `number`. A setting of a kind the phone
 *   does not know is not shown, so a new kind never shows half a control.
 * - `V <value>`: the value it holds now, as `SET_PREF` takes it.
 * - `A <text>`: the area it is shown under; settings of one area stand together.
 * - `T <text>`: its title. `I <text>`: what it does, behind the setting's info button.
 *   `N <text>`: what holds now (a grant missing on the watch), shown under it.
 * - `S <on> <off>`: a switch's two values.
 * - `O <value> <text>`: one of a choice's options and its label, in order.
 * - `R <min> <max>`: a number's range. `Z <value> <text>`: the value that clears a number, and
 *   what an empty field reads as ("No goal").
 *
 * A text attribute may come in several lines, which are joined in order: each line's text is at
 * most [CHUNK_BYTES], so an info of any length fits [WearLinkProtocol.MAX_LINE_LENGTH]. A key or
 * value is a token (letters, digits, `.`, `_`, `-`); text is its UTF-8 bytes in base64url without
 * padding. A line of an attribute the phone does not know is skipped, so the watch may add one.
 * At most [MAX_SETTINGS] settings and [MAX_OPTIONS] options a setting are read.
 *
 * It carries settings, which the watch already sends with `GET_PREF`, and words; no reading and
 * nothing that names the wearer.
 */
object WearLinkSettings {
    const val GET: String = "GET_SETS"
    const val CAPABILITY: String = "ds"
    const val LINE: String = "SETS"

    const val MAX_SETTINGS: Int = 64
    const val MAX_OPTIONS: Int = 16
    const val CHUNK_BYTES: Int = 240

    /** The most characters one setting's text attribute keeps, joined. */
    const val MAX_TEXT_CHARS: Int = 2_000
    private const val MAX_TOKEN_LENGTH: Int = 64

    data class Setting(
        val key: String,
        val area: String,
        val title: String,
        val value: String,
        val control: Control,
        val info: String = "",
        val note: String = "",
    )

    sealed interface Control {
        data class Switch(val on: String, val off: String) : Control
        data class Choice(val options: List<Option>) : Control
        data class Number(val min: Int, val max: Int, val none: Option? = null) : Control
    }

    data class Option(val value: String, val label: String)

    /** The reply's lines for [settings], its `END` line last. Settings beyond [MAX_SETTINGS] are left out and `<more>` says so. */
    fun lines(settings: List<Setting>): List<String> {
        val sent = settings.take(MAX_SETTINGS)
        val lines = ArrayList<String>()
        for (s in sent) {
            val key = token(s.key)
            fun attribute(code: String, vararg args: String) {
                lines += "$LINE $key $code ${args.joinToString(" ")}"
            }
            fun text(code: String, value: String) {
                for (chunk in chunks(value)) attribute(code, chunk)
            }
            attribute(ATTR_KIND, kind(s.control))
            attribute(ATTR_VALUE, token(s.value))
            text(ATTR_AREA, s.area)
            text(ATTR_TITLE, s.title)
            text(ATTR_INFO, s.info)
            text(ATTR_NOTE, s.note)
            when (val c = s.control) {
                is Control.Switch -> attribute(ATTR_SWITCH, token(c.on), token(c.off))
                is Control.Choice -> c.options.take(MAX_OPTIONS).forEach { attribute(ATTR_OPTION, token(it.value), encode(it.label)) }
                is Control.Number -> {
                    attribute(ATTR_RANGE, c.min.toString(), c.max.toString())
                    c.none?.let { attribute(ATTR_NONE, token(it.value), encode(it.label)) }
                }
            }
        }
        lines += WearLinkProtocol.formatEnd(lines.size, sent.size < settings.size)
        return lines
    }

    /** True for a line of the reply: the lines a reader collects until `END`. */
    fun isLine(line: String): Boolean = line.trimStart().startsWith("$LINE ")

    /** The settings in [lines] that are whole and of a kind this side knows, in the order of their first line. */
    fun parse(lines: Iterable<String>): List<Setting> {
        val drafts = LinkedHashMap<String, Draft>()
        for (line in lines) {
            val f = line.trim().split(' ').filter { it.isNotEmpty() }
            if (f.size < 3 || f[0] != LINE || !isToken(f[1])) continue
            val draft = drafts[f[1]] ?: if (drafts.size < MAX_SETTINGS) Draft().also { drafts[f[1]] = it } else continue
            draft.read(f[2], f.drop(3))
        }
        return drafts.mapNotNull { (key, draft) -> draft.build(key) }
    }

    private class Draft {
        var kind: String? = null
        var value: String? = null
        val area = StringBuilder()
        val title = StringBuilder()
        val info = StringBuilder()
        val note = StringBuilder()
        var switch: Control.Switch? = null
        val options = ArrayList<Option>()
        var range: IntRange? = null
        var none: Option? = null

        fun read(code: String, args: List<String>) {
            when (code) {
                ATTR_KIND -> args.singleOrNull()?.let { kind = it }
                ATTR_VALUE -> args.singleOrNull()?.takeIf(::isToken)?.let { value = it }
                ATTR_AREA -> append(area, args)
                ATTR_TITLE -> append(title, args)
                ATTR_INFO -> append(info, args)
                ATTR_NOTE -> append(note, args)
                ATTR_SWITCH -> if (args.size == 2 && args.all(::isToken)) switch = Control.Switch(args[0], args[1])
                ATTR_OPTION -> option(args)?.takeIf { options.size < MAX_OPTIONS }?.let { options += it }
                ATTR_RANGE -> if (args.size == 2) {
                    val min = args[0].toIntOrNull()
                    val max = args[1].toIntOrNull()
                    if (min != null && max != null && min <= max) range = min..max
                }
                ATTR_NONE -> option(args)?.let { none = it }
            }
        }

        fun build(key: String): Setting? {
            val control = when (kind) {
                KIND_SWITCH -> switch
                KIND_CHOICE -> options.takeIf { it.isNotEmpty() }?.let { Control.Choice(it.toList()) }
                KIND_NUMBER -> range?.let { Control.Number(it.first, it.last, none) }
                else -> null
            } ?: return null
            if (title.isEmpty()) return null
            return Setting(
                key = key,
                area = area.toString(),
                title = title.toString(),
                value = value ?: return null,
                control = control,
                info = info.toString(),
                note = note.toString(),
            )
        }

        private fun append(into: StringBuilder, args: List<String>) {
            val text = args.singleOrNull()?.let(::decode) ?: return
            if (into.length + text.length <= MAX_TEXT_CHARS) into.append(text)
        }

        private fun option(args: List<String>): Option? {
            if (args.size != 2 || !isToken(args[0])) return null
            return Option(args[0], decode(args[1]) ?: return null)
        }
    }

    private fun kind(control: Control): String = when (control) {
        is Control.Switch -> KIND_SWITCH
        is Control.Choice -> KIND_CHOICE
        is Control.Number -> KIND_NUMBER
    }

    /** [value] in pieces of at most [CHUNK_BYTES] UTF-8 bytes, cut between characters; none for empty text. */
    private fun chunks(value: String): List<String> {
        val pieces = ArrayList<String>()
        var start = 0
        var bytes = 0
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            val size = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (bytes + size > CHUNK_BYTES) {
                pieces += encode(value.substring(start, i))
                start = i
                bytes = 0
            }
            bytes += size
            i += Character.charCount(cp)
        }
        if (start < value.length) pieces += encode(value.substring(start))
        return pieces
    }

    private fun encode(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8)).ifEmpty { EMPTY }

    private fun decode(field: String): String? {
        if (field == EMPTY) return ""
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getUrlDecoder().decode(field))).toString()
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun isTokenChar(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '_' || c == '-'

    private fun isToken(value: String) = value.isNotEmpty() && value.length <= MAX_TOKEN_LENGTH && value.all(::isTokenChar)

    private fun token(value: String): String =
        value.take(MAX_TOKEN_LENGTH).map { if (isTokenChar(it)) it else '_' }.joinToString("").ifEmpty { "_" }

    private const val EMPTY = "-"
    private const val KIND_SWITCH = "switch"
    private const val KIND_CHOICE = "choice"
    private const val KIND_NUMBER = "number"
    private const val ATTR_KIND = "K"
    private const val ATTR_VALUE = "V"
    private const val ATTR_AREA = "A"
    private const val ATTR_TITLE = "T"
    private const val ATTR_INFO = "I"
    private const val ATTR_NOTE = "N"
    private const val ATTR_SWITCH = "S"
    private const val ATTR_OPTION = "O"
    private const val ATTR_RANGE = "R"
    private const val ATTR_NONE = "Z"
}

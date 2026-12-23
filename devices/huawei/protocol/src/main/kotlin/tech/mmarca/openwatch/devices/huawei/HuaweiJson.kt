package tech.mmarca.openwatch.devices.huawei

/**
 * The little JSON the band speaks inside some messages: written with its keys in the order given
 * (the vendor's app writes them in one order, and nothing says a band reads them in another),
 * read into maps, lists, text, numbers (`Long` or `Double`), booleans and null.
 */
internal object HuaweiJson {

    fun write(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is Boolean, is Int, is Long -> out.append(value.toString())
            is String -> quote(out, value)
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((key, item) in value) {
                    if (!first) out.append(',')
                    first = false
                    quote(out, key.toString())
                    out.append(':')
                    write(out, item)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    write(out, item)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("not a JSON value")
        }
    }

    private fun quote(out: StringBuilder, text: String) {
        out.append('"')
        for (char in text) {
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char < ' ') out.append("\\u%04x".format(char.code)) else out.append(char)
            }
        }
        out.append('"')
    }

    fun parse(text: String): Any? {
        // The band ends its text as C does: with a zero byte, inside the value's length.
        val reader = Reader(text.trimEnd('\u0000'))
        val value = reader.value()
        reader.skipSpace()
        if (!reader.atEnd()) throw HuaweiProtocolException("JSON with text after its end")
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw HuaweiProtocolException("JSON that is not an object")

    private class Reader(private val text: String) {
        private var at = 0

        fun atEnd(): Boolean = at >= text.length

        fun skipSpace() {
            while (at < text.length && text[at].isWhitespace()) at++
        }

        fun value(): Any? {
            skipSpace()
            if (atEnd()) throw malformed()
            return when (val char = text[at]) {
                '{' -> obj()
                '[' -> list()
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (char == '-' || char.isDigit()) number() else throw malformed()
            }
        }

        private fun obj(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            at++
            skipSpace()
            if (peek() == '}') {
                at++
                return out
            }
            while (true) {
                skipSpace()
                if (peek() != '"') throw malformed()
                val key = string()
                skipSpace()
                if (peek() != ':') throw malformed()
                at++
                out[key] = value()
                skipSpace()
                when (peek()) {
                    ',' -> at++
                    '}' -> {
                        at++
                        return out
                    }
                    else -> throw malformed()
                }
            }
        }

        private fun list(): List<Any?> {
            val out = ArrayList<Any?>()
            at++
            skipSpace()
            if (peek() == ']') {
                at++
                return out
            }
            while (true) {
                out += value()
                skipSpace()
                when (peek()) {
                    ',' -> at++
                    ']' -> {
                        at++
                        return out
                    }
                    else -> throw malformed()
                }
            }
        }

        private fun string(): String {
            val out = StringBuilder()
            at++
            while (true) {
                if (atEnd()) throw malformed()
                when (val char = text[at++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (atEnd()) throw malformed()
                        when (val escaped = text[at++]) {
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (at + 4 > text.length) throw malformed()
                                out.append(text.substring(at, at + 4).toIntOrNull(16)?.toChar() ?: throw malformed())
                                at += 4
                            }
                            else -> out.append(escaped)
                        }
                    }
                    else -> out.append(char)
                }
            }
        }

        private fun number(): Any {
            val start = at
            while (at < text.length && (text[at].isDigit() || text[at] in "+-.eE")) at++
            val literal = text.substring(start, at)
            return literal.toLongOrNull() ?: literal.toDoubleOrNull() ?: throw malformed()
        }

        private fun word(word: String, value: Any?): Any? {
            if (!text.startsWith(word, at)) throw malformed()
            at += word.length
            return value
        }

        private fun peek(): Char = if (atEnd()) throw malformed() else text[at]

        private fun malformed() = HuaweiProtocolException("JSON that does not read")
    }
}

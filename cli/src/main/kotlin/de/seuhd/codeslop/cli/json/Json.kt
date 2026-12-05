package de.seuhd.codeslop.cli.json

/**
 * Reads and writes JSON (RFC 8259). An object is a [Map], an array a [List], a number a [Long] or a [Double], and
 * `null` is null.
 */
object Json {
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.skipWhitespace()
        if (!reader.atEnd) reader.fail("unexpected text after the value")
        return value
    }

    /** Writes [value] as compact JSON. */
    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    /** Writes [value] as JSON with each member of an object and each element of an array on a line of its own. */
    fun pretty(value: Any?): String = StringBuilder().also { appendPretty(it, value, "") }.toString()

    private fun appendPretty(
        out: StringBuilder,
        value: Any?,
        indent: String
    ) {
        val inner = "$indent  "
        when {
            value is Map<*, *> && value.isNotEmpty() -> {
                out.append("{\n")
                value.entries.forEachIndexed { index, (key, item) ->
                    out.append(inner)
                    appendString(out, key.toString())
                    out.append(": ")
                    appendPretty(out, item, inner)
                    out.append(if (index < value.size - 1) ",\n" else "\n")
                }
                out.append(indent).append('}')
            }

            value is Iterable<*> && value.any() -> {
                val items = value.toList()
                out.append("[\n")
                items.forEachIndexed { index, item ->
                    out.append(inner)
                    appendPretty(out, item, inner)
                    out.append(if (index < items.size - 1) ",\n" else "\n")
                }
                out.append(indent).append(']')
            }

            else -> {
                append(out, value)
            }
        }
    }

    class JsonException(
        message: String
    ) : IllegalArgumentException(message)

    private fun append(
        out: StringBuilder,
        value: Any?
    ) {
        when (value) {
            null -> {
                out.append("null")
            }

            is String -> {
                appendString(out, value)
            }

            is Number, is Boolean -> {
                out.append(value.toString())
            }

            is Map<*, *> -> {
                out.append('{')
                for ((index, entry) in value.entries.withIndex()) {
                    val (key, item) = entry
                    if (index > 0) out.append(',')
                    appendString(out, key.toString())
                    out.append(':')
                    append(out, item)
                }
                out.append('}')
            }

            is Iterable<*> -> {
                out.append('[')
                for ((index, item) in value.withIndex()) {
                    if (index > 0) out.append(',')
                    append(out, item)
                }
                out.append(']')
            }

            else -> {
                appendString(out, value.toString())
            }
        }
    }

    private fun appendString(
        out: StringBuilder,
        value: String
    ) {
        out.append('"')
        for (c in value) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    private class Reader(
        private val text: String
    ) {
        private var pos = 0

        val atEnd: Boolean get() = pos >= text.length

        fun value(): Any? {
            skipWhitespace()
            return when (val c = peek()) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) number() else fail("unexpected '$c'")
            }
        }

        private fun obj(): Map<String, Any?> {
            val result = linkedMapOf<String, Any?>()
            pos++
            skipWhitespace()
            if (peek() == '}') return result.also { pos++ }
            do {
                skipWhitespace()
                val key = string()
                skipWhitespace()
                if (!consume(':')) fail("expected ':'")
                result[key] = value()
                skipWhitespace()
            } while (consume(','))
            if (!consume('}')) fail("expected '}'")
            return result
        }

        private fun array(): List<Any?> {
            val result = mutableListOf<Any?>()
            pos++
            skipWhitespace()
            if (peek() == ']') return result.also { pos++ }
            do {
                result += value()
                skipWhitespace()
            } while (consume(','))
            if (!consume(']')) fail("expected ']'")
            return result
        }

        private fun string(): String {
            if (!consume('"')) fail("expected a string")
            val out = StringBuilder()
            while (true) {
                if (atEnd) fail("a string is not closed")
                when (val c = text[pos++]) {
                    '"' -> return out.toString()
                    '\\' -> out.append(escape())
                    else -> out.append(c)
                }
            }
        }

        private fun escape(): Char {
            val c = text.getOrNull(pos++)
            val digits = if (c == 'u') text.substring(pos, minOf(pos + HEX_DIGITS, text.length)) else ""
            if (c == 'u') pos += HEX_DIGITS
            return when (c) {
                '"', '\\', '/' -> c
                'u' -> digits.toIntOrNull(HEX)?.toChar()
                else -> ESCAPES[c]
            } ?: fail("unknown escape \\$c$digits")
        }

        private fun number(): Number {
            val start = pos
            while (!atEnd && (text[pos].isDigit() || text[pos] in "+-.eE")) pos++
            val token = text.substring(start, pos)
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: fail("bad number '$token'")
        }

        private fun literal(
            word: String,
            value: Any?
        ): Any? {
            if (!text.startsWith(word, pos)) fail("unexpected text")
            pos += word.length
            return value
        }

        fun skipWhitespace() {
            while (!atEnd && text[pos].isWhitespace()) pos++
        }

        private fun peek(): Char = if (atEnd) fail("unexpected end of the text") else text[pos]

        private fun consume(c: Char): Boolean = (!atEnd && text[pos] == c).also { if (it) pos++ }

        fun fail(message: String): Nothing = throw JsonException("position $pos: $message")

        companion object {
            const val HEX_DIGITS = 4
            const val HEX = 16
            private val ESCAPES = mapOf('b' to '\b', 'f' to '\u000c', 'n' to '\n', 'r' to '\r', 't' to '\t')
        }
    }
}

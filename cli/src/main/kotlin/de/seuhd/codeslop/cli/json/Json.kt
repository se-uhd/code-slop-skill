package de.seuhd.codeslop.cli.json

/**
 * Reads and writes JSON (RFC 8259). An object is a [Map], an array a [List], a number a [Long] or a [Double], and
 * `null` is null. The reader keeps the open objects and arrays on a stack of its own instead of the call stack, so that
 * it reads a value nested to any depth.
 */
object Json {
    fun parse(text: String): Any? = read(Reader(text))

    /**
     * The string values of the JSON [text] in their order, without the member names, each with the number of its line.
     * Like [parse], it throws [JsonException] for a text that is not JSON.
     */
    fun strings(text: String): List<Pair<Int, String>> {
        val reader = Reader(text)
        read(reader)
        var line = 1
        var at = 0
        return reader.strings.map { (offset, value) ->
            line += text.substring(at, offset).count { it == '\n' }
            at = offset
            line to value
        }
    }

    private fun read(reader: Reader): Any? {
        val value = reader.value()
        reader.scanner.skipWhitespace()
        if (!reader.scanner.atEnd) reader.scanner.fail("unexpected text after the value")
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
        when (value) {
            is Map<*, *> if value.isNotEmpty() -> {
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

            is Iterable<*> if value.any() -> {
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
        text: String
    ) {
        val scanner = Scanner(text)
        val strings = mutableListOf<Pair<Int, String>>()

        fun value(): Any? {
            val open = ArrayDeque<Nested>()
            var value = begin(open)
            while (value === Opened || open.isNotEmpty()) {
                value = if (value === Opened) begin(open) else end(open, value)
            }
            return value
        }

        private fun begin(open: ArrayDeque<Nested>): Any? {
            (open.lastOrNull() as? Members)?.next(member())
            scanner.skipWhitespace()
            val nested =
                when (scanner.peek()) {
                    '{' -> Members()
                    '[' -> Elements()
                    else -> return scalar()
                }
            scanner.skip()
            scanner.skipWhitespace()
            return if (scanner.consume(nested.close)) nested.value else Opened.also { open.addLast(nested) }
        }

        private fun end(
            open: ArrayDeque<Nested>,
            item: Any?
        ): Any? {
            val nested = open.last()
            nested.add(item)
            scanner.skipWhitespace()
            if (scanner.consume(',')) return Opened
            if (!scanner.consume(nested.close)) scanner.fail("expected '${nested.close}'")
            return open.removeLast().value
        }

        private fun member(): String {
            scanner.skipWhitespace()
            val key = scanner.string()
            scanner.skipWhitespace()
            if (!scanner.consume(':')) scanner.fail("expected ':'")
            return key
        }

        private fun scalar(): Any? =
            when (val c = scanner.peek()) {
                '"' -> {
                    val offset = scanner.pos
                    scanner.string().also { strings += offset to it }
                }

                't' -> {
                    scanner.literal("true", true)
                }

                'f' -> {
                    scanner.literal("false", false)
                }

                'n' -> {
                    scanner.literal("null", null)
                }

                else -> {
                    if (c == '-' || c.isDigit()) scanner.number() else scanner.fail("unexpected '$c'")
                }
            }
    }

    private object Opened

    private sealed class Nested(
        val close: Char
    ) {
        abstract val value: Any

        abstract fun add(item: Any?)
    }

    private class Members : Nested('}') {
        override val value = linkedMapOf<String, Any?>()
        private var key = ""

        fun next(name: String) {
            key = name
        }

        override fun add(item: Any?) {
            value[key] = item
        }
    }

    private class Elements : Nested(']') {
        override val value = mutableListOf<Any?>()

        override fun add(item: Any?) {
            value += item
        }
    }

    private class Scanner(
        private val text: String
    ) {
        var pos = 0
            private set

        val atEnd: Boolean get() = pos >= text.length

        fun string(): String {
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

        fun number(): Number {
            val start = pos
            while (!atEnd && (text[pos].isDigit() || text[pos] in "+-.eE")) pos++
            val token = text.substring(start, pos)
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: fail("bad number '$token'")
        }

        fun literal(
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

        fun skip() {
            pos++
        }

        fun peek(): Char = if (atEnd) fail("unexpected end of the text") else text[pos]

        fun consume(c: Char): Boolean = (!atEnd && text[pos] == c).also { if (it) pos++ }

        fun fail(message: String): Nothing = throw JsonException("position $pos: $message")

        companion object {
            // External: https://www.rfc-editor.org/rfc/rfc8259#section-7 the escape of a character with four
            // hexadecimal digits
            const val HEX_DIGITS = 4
            const val HEX = 16
            private val ESCAPES = mapOf('b' to '\b', 'f' to '\u000c', 'n' to '\n', 'r' to '\r', 't' to '\t')
        }
    }
}

package de.seuhd.codeslop.cli.config

/**
 * Reads the subset of TOML 1.0 that the configuration of a repository needs. It reads tables, arrays of tables, dotted
 * and quoted keys, and strings on one or several lines. It also reads integers, floats, booleans, arrays, and inline
 * tables. Dates and times are not supported. A table is a [Map], an array is a [List], and an integer is a [Long].
 * The parser keeps the open arrays and inline tables on a stack of its own instead of the call stack, so that it reads
 * a value nested to any depth.
 */
object Toml {
    fun parse(text: String): Map<String, Any?> = Parser(Cursor(text)).document()

    class TomlException(
        message: String
    ) : IllegalArgumentException(message)

    private class Cursor(
        val text: String
    ) {
        var pos = 0

        val atEnd: Boolean get() = pos >= text.length

        fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'

        fun startsWith(prefix: String): Boolean = text.startsWith(prefix, pos)

        fun next(): Char {
            if (atEnd) fail("unexpected end of the file")
            return text[pos++]
        }

        fun expect(c: Char) {
            if (peek() != c) fail("expected '$c'")
            pos++
        }

        fun skipSpaces() {
            while (peek() == ' ' || peek() == '\t') pos++
        }

        fun skipWhitespaceAndComments() {
            while (!atEnd) {
                if (peek() == '#') {
                    while (!atEnd && peek() != '\n') pos++
                } else if (peek().isWhitespace()) {
                    pos++
                } else {
                    return
                }
            }
        }

        fun endOfLine() {
            skipSpaces()
            if (peek() == '#') while (!atEnd && peek() != '\n') pos++
            if (peek() == '\r') pos++
            if (!atEnd && peek() != '\n') fail("unexpected '${peek()}' after a value")
        }

        fun fail(message: String): Nothing {
            val line = text.substring(0, minOf(pos, text.length)).count { it == '\n' } + 1
            throw TomlException("line $line: $message")
        }
    }

    private object Strings {
        // External: https://toml.io/en/v1.0.0#string the escapes of a Unicode scalar value with four or eight
        // hexadecimal digits
        private const val SHORT_ESCAPE_DIGITS = 4
        private const val LONG_ESCAPE_DIGITS = 8
        private const val HEX = 16

        fun basic(cursor: Cursor): String {
            cursor.expect('"')
            val out = StringBuilder()
            while (true) {
                when (val c = cursor.next()) {
                    '"' -> return out.toString()
                    '\\' -> out.append(escape(cursor))
                    '\n' -> cursor.fail("a string ends at the end of the line")
                    else -> out.append(c)
                }
            }
        }

        fun literal(cursor: Cursor): String {
            cursor.expect('\'')
            val end = cursor.text.indexOf('\'', cursor.pos)
            if (end == -1 || '\n' in cursor.text.substring(cursor.pos, end)) {
                cursor.fail("a string ends at the end of the line")
            }
            return cursor.text.substring(cursor.pos, end).also { cursor.pos = end + 1 }
        }

        fun multiLine(
            cursor: Cursor,
            delimiter: String
        ): String {
            cursor.pos += delimiter.length
            if (cursor.startsWith("\r\n")) cursor.pos++
            if (cursor.peek() == '\n') cursor.pos++
            val out = StringBuilder()
            while (!cursor.startsWith(delimiter)) {
                if (cursor.atEnd) cursor.fail("a multi-line string is not closed")
                val c = cursor.next()
                when {
                    delimiter == "'''" || c != '\\' -> out.append(c)
                    cursor.peek().isWhitespace() -> while (cursor.peek().isWhitespace()) cursor.pos++
                    else -> out.append(escape(cursor))
                }
            }
            cursor.pos += delimiter.length
            return out.toString()
        }

        private fun escape(cursor: Cursor): String =
            when (val c = cursor.next()) {
                'n' -> "\n"
                't' -> "\t"
                'r' -> "\r"
                'b' -> "\b"
                'f' -> "\u000c"
                '"' -> "\""
                '\\' -> "\\"
                'u' -> codePoint(cursor, SHORT_ESCAPE_DIGITS)
                'U' -> codePoint(cursor, LONG_ESCAPE_DIGITS)
                else -> cursor.fail("unknown escape \\$c")
            }

        private fun codePoint(
            cursor: Cursor,
            digits: Int
        ): String {
            val hex = cursor.text.substring(cursor.pos, minOf(cursor.pos + digits, cursor.text.length))
            cursor.pos += digits
            return String(Character.toChars(hex.toIntOrNull(HEX) ?: cursor.fail("bad escape \\u$hex")))
        }
    }

    private object Scalars {
        fun read(cursor: Cursor): Any =
            when {
                cursor.startsWith("\"\"\"") -> Strings.multiLine(cursor, "\"\"\"")
                cursor.startsWith("'''") -> Strings.multiLine(cursor, "'''")
                cursor.peek() == '"' -> Strings.basic(cursor)
                cursor.peek() == '\'' -> Strings.literal(cursor)
                else -> scalar(cursor)
            }

        private fun scalar(cursor: Cursor): Any {
            val start = cursor.pos
            while (cursor.peek().isLetterOrDigit() || cursor.peek() in "+-._") cursor.pos++
            val token = cursor.text.substring(start, cursor.pos)
            return when (token) {
                "true" -> true
                "false" -> false
                else -> token.replace("_", "").let { it.toLongOrNull() ?: it.toDoubleOrNull() }
            } ?: cursor.fail("unsupported value '$token'")
        }
    }

    private object Opened

    private sealed class Nested(
        val close: Char
    ) {
        abstract val value: Any

        abstract fun add(item: Any)

        abstract fun skip(cursor: Cursor)
    }

    private class ArrayValue : Nested(']') {
        override val value = mutableListOf<Any?>()

        override fun add(item: Any) {
            value += item
        }

        override fun skip(cursor: Cursor) = cursor.skipWhitespaceAndComments()
    }

    private class TableValue : Nested('}') {
        override val value = linkedMapOf<String, Any?>()
        private var target: MutableMap<String, Any?> = value
        private var key = ""

        fun next(member: Pair<MutableMap<String, Any?>, String>) {
            target = member.first
            key = member.second
        }

        override fun add(item: Any) {
            target[key] = item
        }

        override fun skip(cursor: Cursor) = cursor.skipSpaces()
    }

    private class Parser(
        private val cursor: Cursor
    ) {
        private val root = linkedMapOf<String, Any?>()

        fun document(): Map<String, Any?> {
            var current: MutableMap<String, Any?> = root
            cursor.skipWhitespaceAndComments()
            while (!cursor.atEnd) {
                if (cursor.peek() == '[') {
                    current = header()
                } else {
                    keyValue(current)
                }
                cursor.endOfLine()
                cursor.skipWhitespaceAndComments()
            }
            return root
        }

        private fun header(): MutableMap<String, Any?> {
            cursor.expect('[')
            val array = cursor.peek() == '['
            if (array) cursor.pos++
            val path = key()
            cursor.expect(']')
            if (array) cursor.expect(']')
            val parent = descend(root, path.dropLast(1))
            if (!array) return descend(parent, path.takeLast(1))
            val list = parent.getOrPut(path.last()) { mutableListOf<Any?>() }
            if (list !is MutableList<*>) cursor.fail("${path.joinToString(".")} is not an array of tables")
            @Suppress("UNCHECKED_CAST")
            return linkedMapOf<String, Any?>().also { (list as MutableList<Any?>).add(it) }
        }

        private fun keyValue(table: MutableMap<String, Any?>) {
            val [target, key] = member(table)
            target[key] = value()
        }

        private fun member(table: MutableMap<String, Any?>): Pair<MutableMap<String, Any?>, String> {
            val path = key()
            cursor.expect('=')
            cursor.skipSpaces()
            val target = descend(table, path.dropLast(1))
            if (path.last() in target) cursor.fail("the key ${path.joinToString(".")} is defined twice")
            return target to path.last()
        }

        @Suppress("UNCHECKED_CAST")
        private fun descend(
            table: MutableMap<String, Any?>,
            path: List<String>
        ): MutableMap<String, Any?> =
            path.fold(table) { current, part ->
                when (val next = current.getOrPut(part) { linkedMapOf<String, Any?>() }) {
                    is MutableMap<*, *> -> {
                        next as MutableMap<String, Any?>
                    }

                    is MutableList<*> -> {
                        next.lastOrNull() as? MutableMap<String, Any?>
                            ?: cursor.fail("$part is no table")
                    }

                    else -> {
                        cursor.fail("$part is not a table")
                    }
                }
            }

        private fun key(): List<String> {
            val parts = mutableListOf<String>()
            do {
                if (parts.isNotEmpty()) cursor.pos++
                cursor.skipSpaces()
                parts +=
                    when (cursor.peek()) {
                        '"' -> Strings.basic(cursor)
                        '\'' -> Strings.literal(cursor)
                        else -> bareKey()
                    }
                cursor.skipSpaces()
            } while (cursor.peek() == '.')
            return parts
        }

        private fun bareKey(): String {
            val start = cursor.pos
            while (cursor.peek().isLetterOrDigit() || cursor.peek() in "_-") cursor.pos++
            if (start == cursor.pos) cursor.fail("a key is missing")
            return cursor.text.substring(start, cursor.pos)
        }

        private fun value(): Any {
            val open = ArrayDeque<Nested>()
            var value = begin(open)
            while (value === Opened || open.isNotEmpty()) {
                value = if (value === Opened) begin(open) else end(open, value)
            }
            return value
        }

        private fun begin(open: ArrayDeque<Nested>): Any {
            (open.lastOrNull() as? TableValue)?.let { it.next(member(it.value)) }
            val nested =
                when (cursor.peek()) {
                    '[' -> ArrayValue()
                    '{' -> TableValue()
                    else -> return Scalars.read(cursor)
                }
            cursor.pos++
            nested.skip(cursor)
            return if (cursor.peek() == nested.close) {
                nested.value.also { cursor.pos++ }
            } else {
                Opened.also { open.addLast(nested) }
            }
        }

        private fun end(
            open: ArrayDeque<Nested>,
            item: Any
        ): Any {
            val nested = open.last()
            nested.add(item)
            nested.skip(cursor)
            val comma = cursor.peek() == ','
            if (comma) {
                cursor.pos++
                nested.skip(cursor)
            }
            if (cursor.peek() != nested.close) {
                if (!comma) cursor.fail("expected ',' or '${nested.close}'")
                return Opened
            }
            cursor.pos++
            return open.removeLast().value
        }
    }
}

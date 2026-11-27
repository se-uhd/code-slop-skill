package de.seuhd.codeslop.cli.config

/**
 * Reads the subset of TOML 1.0 that the configuration of a repository needs. It reads tables, arrays of tables, dotted
 * and quoted keys, and strings on one or several lines. It also reads integers, floats, booleans, arrays, and inline
 * tables. Dates and times are not supported. A table is a [Map], an array is a [List], and an integer is a [Long].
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
            val path = key()
            cursor.expect('=')
            cursor.skipSpaces()
            val target = descend(table, path.dropLast(1))
            if (path.last() in target) cursor.fail("the key ${path.joinToString(".")} is defined twice")
            target[path.last()] = value()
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

        private fun value(): Any? =
            when {
                cursor.startsWith("\"\"\"") -> Strings.multiLine(cursor, "\"\"\"")
                cursor.startsWith("'''") -> Strings.multiLine(cursor, "'''")
                cursor.peek() == '"' -> Strings.basic(cursor)
                cursor.peek() == '\'' -> Strings.literal(cursor)
                cursor.peek() == '[' -> items('[', ']', multiLine = true) { value() }
                cursor.peek() == '{' -> inlineTable()
                else -> scalar()
            }

        private fun scalar(): Any {
            val start = cursor.pos
            while (cursor.peek().isLetterOrDigit() || cursor.peek() in "+-._") cursor.pos++
            val token = cursor.text.substring(start, cursor.pos)
            return when (token) {
                "true" -> true
                "false" -> false
                else -> token.replace("_", "").let { it.toLongOrNull() ?: it.toDoubleOrNull() }
            } ?: cursor.fail("unsupported value '$token'")
        }

        private fun inlineTable(): Map<String, Any?> {
            val table = linkedMapOf<String, Any?>()
            items('{', '}', multiLine = false) { keyValue(table) }
            return table
        }

        private fun items(
            open: Char,
            close: Char,
            multiLine: Boolean,
            item: () -> Any?
        ): List<Any?> {
            cursor.expect(open)
            val values = mutableListOf<Any?>()
            val skip = if (multiLine) cursor::skipWhitespaceAndComments else cursor::skipSpaces
            skip()
            while (cursor.peek() != close) {
                values += item()
                skip()
                if (cursor.peek() == ',') {
                    cursor.pos++
                    skip()
                } else if (cursor.peek() != close) {
                    cursor.fail("expected ',' or '$close'")
                }
            }
            cursor.pos++
            return values
        }
    }
}

package de.seuhd.codeslop.cli.config

/**
 * Reads the subset of TOML 1.0 that the configuration of a repository needs: tables, arrays of tables, dotted and quoted
 * keys, basic and literal strings on one or several lines, integers, floats, booleans, arrays, and inline tables. Dates
 * and times are not supported. A table is a [Map], an array is a [List], and an integer is a [Long].
 */
object Toml {
    fun parse(text: String): Map<String, Any?> = Parser(text).document()

    class TomlException(
        message: String,
    ) : IllegalArgumentException(message)

    private class Parser(
        private val text: String,
    ) {
        private var pos = 0
        private val root = linkedMapOf<String, Any?>()

        fun document(): Map<String, Any?> {
            var current: MutableMap<String, Any?> = root
            while (true) {
                skipBlankLines()
                if (pos >= text.length) return root
                if (peek() == '[') {
                    current = header()
                } else {
                    keyValue(current)
                }
                endOfLine()
            }
        }

        private fun header(): MutableMap<String, Any?> {
            pos++
            val array = peek() == '['
            if (array) pos++
            skipSpaces()
            val path = key()
            skipSpaces()
            expect(']')
            if (array) expect(']')
            val parent = descend(root, path.dropLast(1))
            return if (array) {
                @Suppress("UNCHECKED_CAST")
                val list = parent.getOrPut(path.last()) { mutableListOf<Any?>() } as? MutableList<Any?>
                    ?: fail("${path.joinToString(".")} is not an array of tables")
                linkedMapOf<String, Any?>().also { list.add(it) }
            } else {
                descend(parent, path.takeLast(1))
            }
        }

        private fun keyValue(table: MutableMap<String, Any?>) {
            val path = key()
            skipSpaces()
            expect('=')
            skipSpaces()
            val target = descend(table, path.dropLast(1))
            if (path.last() in target) fail("the key ${path.joinToString(".")} is defined twice")
            target[path.last()] = value()
        }

        @Suppress("UNCHECKED_CAST")
        private fun descend(
            table: MutableMap<String, Any?>,
            path: List<String>,
        ): MutableMap<String, Any?> {
            var current = table
            for (part in path) {
                current =
                    when (val next = current.getOrPut(part) { linkedMapOf<String, Any?>() }) {
                        is MutableMap<*, *> -> next as MutableMap<String, Any?>
                        is MutableList<*> -> (next.lastOrNull() as? MutableMap<String, Any?>) ?: fail("$part is not a table")
                        else -> fail("$part is not a table")
                    }
            }
            return current
        }

        private fun key(): List<String> {
            val parts = mutableListOf<String>()
            while (true) {
                skipSpaces()
                parts +=
                    when (peek()) {
                        '"' -> basicString()
                        '\'' -> literalString()
                        else -> bareKey()
                    }
                skipSpaces()
                if (peek() != '.') return parts
                pos++
            }
        }

        private fun bareKey(): String {
            val start = pos
            while (pos < text.length && (text[pos].isLetterOrDigit() || text[pos] == '_' || text[pos] == '-')) pos++
            if (start == pos) fail("a key is missing")
            return text.substring(start, pos)
        }

        private fun value(): Any? =
            when {
                text.startsWith("\"\"\"", pos) -> multiLineString("\"\"\"", escapes = true)
                text.startsWith("'''", pos) -> multiLineString("'''", escapes = false)
                peek() == '"' -> basicString()
                peek() == '\'' -> literalString()
                peek() == '[' -> array()
                peek() == '{' -> inlineTable()
                text.startsWith("true", pos) -> true.also { pos += "true".length }
                text.startsWith("false", pos) -> false.also { pos += "false".length }
                else -> number()
            }

        private fun number(): Any {
            val start = pos
            while (pos < text.length && (text[pos].isLetterOrDigit() || text[pos] in "+-._")) pos++
            val token = text.substring(start, pos).replace("_", "")
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: fail("unsupported value '$token'")
        }

        private fun array(): List<Any?> {
            expect('[')
            val items = mutableListOf<Any?>()
            while (true) {
                skipWhitespaceAndComments()
                if (peek() == ']') {
                    pos++
                    return items
                }
                items += value()
                skipWhitespaceAndComments()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return items
                    }
                    else -> fail("expected ',' or ']' in an array")
                }
            }
        }

        private fun inlineTable(): Map<String, Any?> {
            expect('{')
            val table = linkedMapOf<String, Any?>()
            skipSpaces()
            if (peek() == '}') {
                pos++
                return table
            }
            while (true) {
                skipSpaces()
                keyValue(table)
                skipSpaces()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return table
                    }
                    else -> fail("expected ',' or '}' in an inline table")
                }
            }
        }

        private fun basicString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = next()
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> out.append(escape())
                    '\n' -> fail("a string ends at the end of the line")
                    else -> out.append(c)
                }
            }
        }

        private fun literalString(): String {
            expect('\'')
            val end = text.indexOf('\'', pos)
            if (end < 0 || text.indexOf('\n', pos).let { it in 0 until end }) fail("a string ends at the end of the line")
            return text.substring(pos, end).also { pos = end + 1 }
        }

        private fun multiLineString(
            delimiter: String,
            escapes: Boolean,
        ): String {
            pos += delimiter.length
            if (peek() == '\n') {
                pos++
            } else if (text.startsWith("\r\n", pos)) {
                pos += 2
            }
            val out = StringBuilder()
            while (true) {
                if (pos >= text.length) fail("a multi-line string is not closed")
                if (text.startsWith(delimiter, pos)) {
                    pos += delimiter.length
                    return out.toString()
                }
                val c = next()
                if (escapes && c == '\\') {
                    if (peek() == '\n' || peek() == ' ' || peek() == '\r') {
                        while (pos < text.length && text[pos].isWhitespace()) pos++
                    } else {
                        out.append(escape())
                    }
                } else {
                    out.append(c)
                }
            }
        }

        private fun escape(): String =
            when (val c = next()) {
                'n' -> "\n"
                't' -> "\t"
                'r' -> "\r"
                'b' -> "\b"
                'f' -> "\u000c"
                '"' -> "\""
                '\\' -> "\\"
                'u' -> codePoint(4)
                'U' -> codePoint(8)
                else -> fail("unknown escape \\$c")
            }

        private fun codePoint(digits: Int): String {
            val hex = text.substring(pos, minOf(pos + digits, text.length))
            pos += digits
            return String(Character.toChars(hex.toIntOrNull(16) ?: fail("bad escape \\u$hex")))
        }

        private fun skipSpaces() {
            while (pos < text.length && (text[pos] == ' ' || text[pos] == '\t')) pos++
        }

        private fun skipComment() {
            if (peek() == '#') while (pos < text.length && text[pos] != '\n') pos++
        }

        private fun skipWhitespaceAndComments() {
            while (pos < text.length) {
                skipComment()
                if (pos < text.length && text[pos].isWhitespace()) pos++ else return
            }
        }

        private fun skipBlankLines() = skipWhitespaceAndComments()

        private fun endOfLine() {
            skipSpaces()
            skipComment()
            if (pos < text.length && text[pos] == '\r') pos++
            if (pos < text.length && text[pos] != '\n') fail("unexpected '${text[pos]}' after a value")
        }

        private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'

        private fun next(): Char {
            if (pos >= text.length) fail("unexpected end of the file")
            return text[pos++]
        }

        private fun expect(c: Char) {
            if (peek() != c) fail("expected '$c'")
            pos++
        }

        private fun fail(message: String): Nothing {
            val line = text.substring(0, minOf(pos, text.length)).count { it == '\n' } + 1
            throw TomlException("line $line: $message")
        }
    }
}

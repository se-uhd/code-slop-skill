package de.seuhd.codeslop.cli.util

/**
 * Comma-separated values as RFC 4180 defines them, with an LF at the end of each record (ADR 005). [format] quotes a
 * field that holds a comma, a quote, a CR, or an LF, and doubles each quote in it. [parse] also reads CRLF line ends,
 * and it skips empty lines.
 */
object Csv {
    /** A record of a CSV text that starts on [line], with its [fields], which are null when it breaks RFC 4180. */
    data class Record(
        val line: Int,
        val fields: List<String>?
    )

    /** The CSV text of [records], one record per line. */
    fun format(records: List<List<String>>): String = records.joinToString("") { record(it) + "\n" }

    /** The records of [text]. A record that breaks RFC 4180 ends at the next line end outside a quoted field. */
    fun parse(text: String): List<Record> = Reader(text).records()

    private fun record(fields: List<String>): String =
        if (fields == listOf("")) "\"\"" else fields.joinToString(",", transform = ::field)

    private fun field(value: String): String =
        if (value.indexOfAny(SPECIAL) >= 0) "\"${value.replace("\"", "\"\"")}\"" else value

    private val SPECIAL = charArrayOf(',', '"', '\r', '\n')

    private class Reader(
        private val text: String
    ) {
        private var index = 0
        private var line = 1

        fun records(): List<Record> =
            buildList {
                while (index < text.length) {
                    if (!skipLineEnd()) add(record())
                }
            }

        private fun record(): Record {
            val start = line
            val fields = mutableListOf<String>()
            var field = field()
            while (field != null) {
                fields += field
                if (!at(',')) break
                index++
                field = field()
            }
            val valid = field != null && (index == text.length || skipLineEnd())
            if (!valid) skipLine()
            return Record(start, fields.takeIf { valid })
        }

        private fun field(): String? = if (at('"')) quoted() else plain()

        private fun plain(): String? {
            val end = text.indexOfAny(charArrayOf(',', '\r', '\n'), index).takeIf { it >= 0 } ?: text.length
            val value = text.substring(index, end)
            index = end
            return value.takeIf { '"' !in it }
        }

        private fun quoted(): String? {
            val value = StringBuilder()
            index++
            while (index < text.length) {
                val c = text[index++]
                when {
                    c != '"' -> value.append(c).also { if (c == '\n') line++ }
                    at('"') -> value.append(c).also { index++ }
                    else -> return value.toString()
                }
            }
            return null
        }

        private fun at(c: Char): Boolean = text.getOrNull(index) == c

        private fun skipLineEnd(): Boolean {
            val length =
                when {
                    text.startsWith("\r\n", index) -> 2
                    at('\n') -> 1
                    else -> 0
                }
            index += length
            if (length > 0) line++
            return length > 0
        }

        private fun skipLine() {
            val end = text.indexOf('\n', index)
            if (end == -1) {
                index = text.length
            } else {
                index = end + 1
                line++
            }
        }
    }
}

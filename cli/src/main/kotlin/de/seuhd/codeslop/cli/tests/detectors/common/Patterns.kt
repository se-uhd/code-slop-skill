package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Span
import de.seuhd.codeslop.cli.lang.Syntax
import de.seuhd.codeslop.cli.lang.Token

internal class Patterns(
    private val file: SourceFile
) {
    private val patterns: Set<Int> by lazy {
        val tokens = file.tokens
        file.calls
            .filter { it.name in CONSTRUCTORS }
            .flatMap { call ->
                call.arguments
                    .firstOrNull()
                    ?.filter { tokens[it].kind == Token.Kind.STRING }
                    .orEmpty()
            }.toSet()
    }

    /** Whether the string literal at [span] is a regular expression. */
    fun matches(span: Span): Boolean {
        val syntax = file.language.syntax
        val literal = syntax is Syntax.CLike && syntax.regexLiterals && file.text.getOrNull(span.start - 1) == '/'
        return literal || maxOf(file.tokens.indexAt(span.start + 1) - 1, 0) in patterns
    }

    companion object {
        private val CONSTRUCTORS =
            setOf("Regex", "RegExp", "re.compile", "re.search", "re.match", "re.fullmatch", "regexp.MustCompile")
        private val CLASSES = setOf('d', 'D', 's', 'S', 'w', 'W', 'b', 'B', 'A', 'z', 'Z', 'G')
        private val SPACES = setOf('n', 'r', 't', 'f', 'v')
        private const val QUANTIFIERS = "*+?{"
        private const val SEPARATORS = "|()^$"
        private const val GROUP_KINDS = ":)>=!"

        /**
         * The literal parts of the regular expression [source] between its operators, such as `.*`, a group, or an
         * anchor, without the escapes of the literal characters, such as `\/` and `\.`.
         */
        fun parts(source: String): List<String> {
            val split = Split(source)
            while (split.index < source.length) {
                split.step()
                split.index++
            }
            split.cut()
            return split.parts.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
        }

        private class Split(
            private val source: String
        ) {
            val parts = mutableListOf<String>()
            private val part = StringBuilder()
            var index = 0

            fun cut() {
                parts += part.toString()
                part.clear()
            }

            fun step() {
                val char = source[index]
                when {
                    char == '\\' && index + 1 < source.length -> {
                        escape(source[++index])
                    }

                    char == '[' -> {
                        cut().also { index = classEnd(source, index) }
                    }

                    char == '(' && source.getOrNull(index + 1) == '?' -> {
                        cut().also {
                            index =
                                groupStart(source, index + 2)
                        }
                    }

                    char == '.' || char in SEPARATORS -> {
                        cut()
                    }

                    char in QUANTIFIERS -> {
                        quantifier(char)
                    }

                    else -> {
                        part.append(char)
                    }
                }
            }

            private fun escape(escaped: Char) {
                when {
                    escaped in CLASSES || escaped.isDigit() -> cut()
                    escaped in SPACES -> part.append(' ')
                    else -> part.append(escaped)
                }
            }

            private fun quantifier(char: Char) {
                if (part.isNotEmpty()) part.setLength(part.length - 1)
                cut()
                if (char == '{') index = source.indexOf('}', index).takeIf { it >= 0 } ?: source.length
            }
        }

        private fun groupStart(
            source: String,
            from: Int
        ): Int {
            var index = from
            while (index < source.length && source[index] !in GROUP_KINDS) index++
            return index
        }

        private fun classEnd(
            source: String,
            open: Int
        ): Int {
            var index = open + 1
            if (source.getOrNull(index) == '^') index++
            if (source.getOrNull(index) == ']') index++
            while (index < source.length && source[index] != ']') {
                if (source[index] == '\\') index++
                index++
            }
            return index
        }
    }
}

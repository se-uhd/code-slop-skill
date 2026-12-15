package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * YAML comments and scalars. A comment opens at the start of a line or after white space, and a quote opens
 * a scalar only where a value starts. A block scalar holds the lines below it that are indented deeper than its key or
 * its `-`.
 */
class YamlLexerTest {
    private fun comments(text: String): List<String> =
        Lexer.lex(text, Syntax.Yaml).comments.map { text.substring(it.range) }

    private fun strings(text: String): List<String> =
        Lexer.lex(text, Syntax.Yaml).strings.map { text.substring(it.range) }

    @Test
    fun `opens a comment at the start of a line and after white space, but not inside a word`() {
        val text = "# a\nkey: value#b # c\n  # d\nurl: http://x/#e\n- f\t# g\nkey: value# h"

        assertThat(comments(text)).containsExactly("# a", "# c", "# d", "# g")
        assertThat(Lexer.lex(text, Syntax.Yaml).code.lines()[1]).isEqualTo("key: value#b    ")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("quotedScalars")
    fun `reads a quote where a value starts as a scalar, in which a hash is text`(
        text: String,
        scalars: List<String>,
        comment: String
    ) {
        assertThat(strings(text)).containsExactlyElementsOf(scalars)
        assertThat(comments(text)).containsExactly(comment)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "key: don't # c'",
            "key: 5'10\" # c'",
            "run: echo \"a # c'",
            "key:'x # c'",
            "key: a-'x # c'",
            "key: x 'y # c'",
            "x 'y # c'",
            "key: a- 'x # c'"
        ]
    )
    fun `keeps a quote inside a plain scalar as text, so a hash after white space opens a comment`(text: String) {
        assertThat(strings(text)).isEmpty()
        assertThat(comments(text)).containsExactly("# c'")
    }

    @Test
    fun `reads a double-quoted scalar with escapes and a single-quoted one over several lines`() {
        val text = "a: \"x \\\" # y\n  z\" # c\nb: 'p\n  # q' # d\n"

        assertThat(strings(text)).containsExactly("x \\\" # y\n  z", "p\n  # q")
        assertThat(comments(text)).containsExactly("# c", "# d")
    }

    @Test
    fun `takes a quote without its close to the end of the text`() {
        assertThat(strings("a: 'x # y\nb: 1")).containsExactly("x # y\nb: 1")
        assertThat(comments("a: 'x # y\nb: 1")).isEmpty()
    }

    @Test
    fun `reads the lines of a block scalar that are indented deeper than its key as a string`() {
        val text = "run: | # the script\n  # not a comment\n  echo 'a\n\n  b # c\nnext: 1 # d\n"

        assertThat(strings(text)).containsExactly("  # not a comment\n  echo 'a\n\n  b # c")
        assertThat(comments(text)).containsExactly("# the script", "# d")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("blockScalars")
    fun `ends a block scalar at the first line that is not indented deeper than its key or its dash`(
        text: String,
        string: String,
        comments: List<String>
    ) {
        assertThat(strings(text)).containsExactly(string)
        assertThat(comments(text)).containsExactlyElementsOf(comments)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "key: |x\n  # y",
            "key: a|\n  # y",
            "key: | x\n  # y",
            "| x\n  # y",
            "key: x >\n  # y",
            "key: |#c\n  # y"
        ]
    )
    fun `does not open a block scalar at a bar or an angle bracket that does not start a header`(text: String) {
        assertThat(strings(text)).isEmpty()
        assertThat(comments(text)).containsExactly("# y")
    }

    private companion object {
        @JvmStatic
        fun quotedScalars(): List<Arguments> =
            listOf(
                Arguments.of("key: \"a # b\" # c", listOf("a # b"), "# c"),
                Arguments.of("key: 'a # b' # c", listOf("a # b"), "# c"),
                Arguments.of("- 'a # b' # c", listOf("a # b"), "# c"),
                Arguments.of("[\"a # b\", 'c # d'] # e", listOf("a # b", "c # d"), "# e"),
                Arguments.of("{k: 'a # b',x: \"c\"} # e", listOf("a # b", "c"), "# e"),
                Arguments.of("key: !!str 'a # b' # c", listOf("a # b"), "# c"),
                Arguments.of("key: &base \"a # b\" # c", listOf("a # b"), "# c"),
                Arguments.of("? 'a # b' # c", listOf("a # b"), "# c"),
                Arguments.of("'a # b': c # d", listOf("a # b"), "# d"),
                Arguments.of("key: 'it''s # here' # c", listOf("it''s # here"), "# c"),
                Arguments.of("  'a # b' # c", listOf("a # b"), "# c"),
                Arguments.of("key: '' # c", listOf(""), "# c")
            )

        @JvmStatic
        fun blockScalars(): List<Arguments> =
            listOf(
                Arguments.of("steps:\n  - run: |\n      # x\n    # y\n  # z", "      # x", listOf("# y", "# z")),
                Arguments.of("list:\n  - |\n    # x\n   # y\n  # z", "    # x\n   # y", listOf("# z")),
                Arguments.of("- key: >-\n    # x\n  other: 1 # y", "    # x", listOf("# y")),
                Arguments.of("key: |2+\n  # x\n# y", "  # x", listOf("# y")),
                Arguments.of("key: !!str |\n  # x\n# y", "  # x", listOf("# y")),
                Arguments.of("key: >\n\n# y", "", listOf("# y")),
                Arguments.of("key: |\r\n  # x\r\n# y", "  # x\r", listOf("# y")),
                Arguments.of("a:\n  |\n    # x\n# c", "    # x", listOf("# c")),
                Arguments.of("list:\n  -\t|\n    # x\n  # z", "    # x", listOf("# z"))
            )
    }
}

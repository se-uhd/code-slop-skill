package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class ShellLexerTest {
    private fun comments(text: String): List<String> =
        Lexer.lex(text, Syntax.Shell).comments.map { text.substring(it.range) }

    private fun strings(text: String): List<String> =
        Lexer.lex(text, Syntax.Shell).strings.map { text.substring(it.range) }

    @ParameterizedTest(name = "{0}")
    @MethodSource("comments")
    fun `reads a hash as a comment only where a word starts`(
        text: String,
        expected: List<String>
    ) {
        assertThat(comments(text)).isEqualTo(expected)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("quotes")
    fun `reads quotes with the escapes of the shell`(
        text: String,
        expected: List<String>
    ) {
        assertThat(strings(text)).isEqualTo(expected)
    }

    @Test
    fun `reads a text that ends in a backslash`() {
        val text = "echo a \\"

        assertThat(Lexer.lex(text, Syntax.Shell).code).isEqualTo(text)
    }

    @Test
    fun `blanks the body of a heredoc up to its delimiter line`() {
        val text = $$"cat <<EOF\nhello $x\nEOF\necho done"

        assertThat(strings(text)).containsExactly($$"hello $x\n")
        assertThat(Lexer.lex(text, Syntax.Shell).code).isEqualTo("cat <<EOF\n        \nEOF\necho done")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("heredocs")
    fun `reads the body of each heredoc that a line opens`(
        text: String,
        expected: List<String>
    ) {
        assertThat(strings(text)).isEqualTo(expected)
    }

    @Test
    fun `reads the bodies of two heredocs that one line opens in their order`() {
        assertThat(strings("cat <<A <<'B'\none\nA\ntwo\nB\necho")).containsExactly("one\n", "two\n")
    }

    @Test
    fun `reads a hash in the body of a heredoc as text`() {
        val text = "cat <<EOF\n# not\nEOF\n# yes"

        assertThat(strings(text)).containsExactly("# not\n")
        assertThat(comments(text)).containsExactly("# yes")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("patterns")
    fun `reads the patterns of the clauses of a case statement`(
        text: String,
        expected: List<String>
    ) {
        assertThat(patterns(text)).isEqualTo(expected)
    }

    @Test
    fun `blanks the brackets of a pattern, which are no brackets of the code`() {
        val text = $$"case $1 in\n    (a | 'b c') echo d ;;\nesac\n"

        assertThat(Lexer.lex(text, Syntax.Shell).code).isEqualTo($$"case $1 in\n     a | '   '  echo d ;;\nesac\n")
    }

    @Test
    fun `ends a substitution at its bracket after the patterns of a case statement in it`() {
        val text = $$"echo \"$(case $1 in a) echo b ;; esac) and the rest\"\n"

        assertThat(strings(text)).containsExactly("", " and the rest")
        assertThat(patterns(text)).containsExactly("a)")
    }

    private fun patterns(text: String): List<String> =
        Lexer.lex(text, Syntax.Shell).patterns.map { text.substring(it.range) }

    companion object {
        @JvmStatic
        fun patterns(): List<Arguments> =
            listOf(
                Arguments.of(
                    $$"case $1 in\n  a) printf '%s' 'x' ;;\n  b | c) echo y ;;\nesac\n",
                    listOf("a)", "b | c)")
                ),
                Arguments.of(
                    $$"case $x in h) echo a ;; i) echo b ;;& *) echo c ;& j) : ;; esac\n",
                    listOf("h)", "i)", "*)", "j)")
                ),
                Arguments.of(
                    $$"case \"$*\" in\n  'print system') : ;;\n  *\"$URL\"*) :\nesac\n",
                    listOf("'print system')", $$"*\"$URL\"*)")
                ),
                Arguments.of($$"case $a in x) case $b in y) : ;; esac ;; z) : ;; esac\n", listOf("x)", "y)", "z)")),
                Arguments.of($$"case $a in\n  # The first.\n  @(x|y)) : ;;\nesac\n", listOf("@(x|y))")),
                Arguments.of($$"if true; then case $a in x) :; esac; fi\n", listOf("x)")),
                Arguments.of($$"case $a in\n  x) : ;;\nesac\ny) :\n", listOf("x)")),
                Arguments.of("echo case in a)\nx=case\nfor i in a) b; do :; done\n", emptyList<String>()),
                Arguments.of($$"case $a in\n  x\n  y) :\nesac\n", emptyList<String>())
            )

        @JvmStatic
        fun comments(): List<Arguments> =
            listOf(
                Arguments.of("# a\necho b", listOf("# a")),
                Arguments.of("echo a # b\necho c", listOf("# b")),
                Arguments.of("echo a\t# b", listOf("# b")),
                Arguments.of("echo a;# b", listOf("# b")),
                Arguments.of("echo a #b", listOf("#b")),
                Arguments.of("echo a# b", emptyList<String>()),
                Arguments.of($$"echo a#b ${#x}", emptyList<String>()),
                Arguments.of("echo \\# a", emptyList<String>()),
                Arguments.of("sort < in.txt # b", listOf("# b")),
                Arguments.of("x=$((1 + 2", emptyList<String>())
            )

        @JvmStatic
        fun quotes(): List<Arguments> =
            listOf(
                Arguments.of("echo 'a\\' b", listOf("a\\")),
                Arguments.of("echo \"a\\\"b\nc\" d", listOf("a\\\"b\nc")),
                Arguments.of("echo \\'a", emptyList<String>()),
                Arguments.of("echo \\\"a \"b\"", listOf("b")),
                Arguments.of("echo 'a", listOf("a")),
                Arguments.of("echo \"a", listOf("a"))
            )

        @JvmStatic
        fun heredocs(): List<Arguments> =
            listOf(
                Arguments.of($$"cat <<'EOF'\na $b\nEOF\n", listOf($$"a $b\n")),
                Arguments.of("cat << \"EOF\"\na\nEOF\n", listOf("a\n")),
                Arguments.of("cat <<-EOF\n\ta\n\tEOF\n", listOf("\ta\n")),
                Arguments.of("cat <<EOF | grep 'a'\nx\nEOF\n", listOf("a", "x\n")),
                Arguments.of("cat <<EOF\na\nb", listOf("a\nb")),
                Arguments.of("cat <<EOF\na\n", listOf("a\n")),
                Arguments.of("echo $((1 << 2))", emptyList<String>())
            )
    }
}

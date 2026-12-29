package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.go.GoLanguage
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.python.PythonLanguage
import de.seuhd.codeslop.cli.lang.swift.SwiftLanguage
import de.seuhd.codeslop.cli.lang.typescript.TypeScriptLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class LexerCasesTest {
    private data class Parts(
        val code: String,
        val comments: List<String>,
        val strings: List<String>
    )

    private fun lex(
        text: String,
        language: LanguageAdapter
    ): Parts {
        val result = Lexer.lex(text, language.syntax)
        return Parts(
            result.code,
            result.comments.map { text.substring(it.range) },
            result.strings.map { text.substring(it.range) }
        )
    }

    private val kotlin = KotlinLanguage()
    private val typescript = TypeScriptLanguage()

    @Test
    fun `blanks a line comment up to the line break`() {
        val parts = lex("val a = 1 // one\nval b = 2", kotlin)

        assertThat(parts.comments).containsExactly("// one")
        assertThat(parts.code).isEqualTo("val a = 1       \nval b = 2")
    }

    @Test
    fun `blanks a block comment over several lines and keeps its line breaks`() {
        val parts = lex("a /* x\ny */ b", kotlin)

        assertThat(parts.comments).containsExactly("/* x\ny */")
        assertThat(parts.code.lines()).containsExactly("a     ", "     b")
    }

    @Test
    fun `takes a block comment without its close to the end of the text`() {
        assertThat(lex("a /* b\nc", kotlin).comments).containsExactly("/* b\nc")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("blockComments")
    fun `ends a block comment at the close that matches its nesting`(
        language: LanguageAdapter,
        text: String,
        comment: String
    ) {
        assertThat(lex(text, language).comments).containsExactly(comment)
    }

    @Test
    fun `reads a Lua block comment before the line comment that its opener starts with`() {
        val parts = lex("--[[ a\nb ]] c -- d", CommentLanguages.LUA)

        assertThat(parts.comments).containsExactly("--[[ a\nb ]]", "-- d")
        assertThat(parts.code).isEqualTo("      \n     c     ")
    }

    @Test
    fun `reads a language without block comments`() {
        val parts = lex("# a\nx = '/* b */' /* c */ y", PythonLanguage())

        assertThat(parts.comments).containsExactly("# a")
        assertThat(parts.strings).containsExactly("/* b */")
        assertThat(parts.code).isEqualTo("   \nx = '       ' /* c */ y")
    }

    @Test
    fun `goes on with a comment of jq after a line that ends with an odd number of backslashes, as its manual shows`() {
        val text =
            "[\n  1,\n  # foo \\\n  2,\n  # bar \\\\\n  3,\n  4, # baz \\\\\\\n  5, \\\n  6,\n  7\n" +
                "  # comment \\\n    comment \\\n    comment\n]"

        val parts = lex(text, CommentLanguages.JQ)

        assertThat(parts.comments).containsExactly(
            "# foo \\\n  2,",
            "# bar \\\\",
            "# baz \\\\\\\n  5, \\\n  6,",
            "# comment \\\n    comment \\\n    comment"
        )
        assertThat(parts.code.filter(Char::isDigit)).isEqualTo("1347")
    }

    @Test
    fun `ends a comment of jq at the end of the text after a backslash`() {
        assertThat(lex("1 # a \\", CommentLanguages.JQ).comments).containsExactly("# a \\")
    }

    @Test
    fun `ends a comment after a backslash at the line break in a language without continued comments`() {
        assertThat(lex("# a \\\nb = 1", PythonLanguage()).comments).containsExactly("# a \\")
    }

    @Test
    fun `reads a comment of a unit of systemd only where a line starts after white space`() {
        val text = "# a\n  ; b\n\t# c\n[Service]\nExecStart=/bin/sh -c 'echo # d; true' ; e\n"

        val parts = lex(text, CommentLanguages.SYSTEMD)

        assertThat(parts.comments).containsExactly("# a", "; b", "# c")
        assertThat(parts.strings).isEmpty()
        assertThat(parts.code.lines()[4]).isEqualTo("ExecStart=/bin/sh -c 'echo # d; true' ; e")
    }

    @Test
    fun `reads a comment of TOML outside its four forms of string`() {
        val text = "a = \"b # c\" # d\ne = 'C:\\x # f' # g\nh = \"\"\"i\n# j\"\"\"\" # k\nl = '''m\n# n''' # o\n"

        val parts = lex(text, CommentLanguages.TOML)

        assertThat(parts.comments).containsExactly("# d", "# g", "# k", "# o")
        assertThat(parts.strings).containsExactly("b # c", "C:\\x # f", "i\n# j\"", "m\n# n")
    }

    @Test
    fun `reads a comment of XML between its delimiters, and none in a CDATA section`() {
        val text = "<?xml version=\"1.0\"?>\n<!-- a\n  b -->\n<x a=\"#\"><![CDATA[<!-- c -->]]></x> <!-- d -->"

        val parts = lex(text, CommentLanguages.XML)

        assertThat(parts.comments).containsExactly("<!-- a\n  b -->", "<!-- d -->")
        assertThat(parts.strings).containsExactly("<!-- c -->")
    }

    @Test
    fun `reads a comment of a Dockerfile only where a line starts, and none in the body of a heredoc`() {
        val text =
            "# syntax=docker/dockerfile:1\nFROM debian\n  # a\nRUN echo # b \\\n# c\n  && true\n" +
                "RUN <<EOF python3\n#!/usr/bin/env python3\n# d\nEOF\n# e\nCOPY <<-'A' <<B /x\n\t# f\n\tA\n# g\nB\n" +
                "RUN cat <<< \"x\" && echo $((1<<2))\n# h\n"

        val parts = lex(text, CommentLanguages.DOCKERFILE)

        assertThat(parts.comments).containsExactly("# syntax=docker/dockerfile:1", "# a", "# c", "# e", "# h")
        assertThat(parts.strings).containsExactly("#!/usr/bin/env python3\n# d\n", "\t# f\n", "# g\n")
    }

    @Test
    fun `ends the body of a heredoc of a Dockerfile only at a line that is its delimiter as written`() {
        val parts = lex("RUN <<EOF\nEO\\\nF\n# a\nEOF\n# b\n", CommentLanguages.DOCKERFILE)

        assertThat(parts.comments).containsExactly("# b")
        assertThat(parts.strings).containsExactly("EO\\\nF\n# a\n")
    }

    @Test
    fun `reads a shift of Kotlin as code, since only a language with heredocs opens one at two angle brackets`() {
        val parts = lex("val a = b << c\n// d\nc\n", kotlin)

        assertThat(parts.comments).containsExactly("// d")
        assertThat(parts.strings).isEmpty()
    }

    @Test
    fun `reads a comment of newsyslog conf unless a backslash comes right before its hash`() {
        val parts = lex("# a\n/var/log/x\\#1.log 640 3 1000 * J # b\n", CommentLanguages.NEWSYSLOG)

        assertThat(parts.comments).containsExactly("# a", "# b")
    }

    @Test
    fun `reads no comment in a slashy string of Groovy or in a string of JSON`() {
        val groovy = lex("a = b =~ /\\/*x/ // c\n", CommentLanguages.GROOVY)
        val json = lex("{ \"a\": \"//b\" } /* c */ // d\n", CommentLanguages.JSON)

        assertThat(groovy.comments).containsExactly("// c")
        assertThat(json.comments).containsExactly("/* c */", "// d")
    }

    @Test
    fun `reads a comment of a properties file only at the start of a line`() {
        val parts = lex("# a\nb=1 # c\n ! d\n", CommentLanguages.PROPERTIES)

        assertThat(parts.comments).containsExactly("# a", "! d")
    }

    @Test
    fun `reads a comment of a shellcheckrc file also right after a value, and none in a quoted value`() {
        val text = "# a\ndisable=SC2086#b\nsource-path=\"x # y\" # c\nsource-path='z # w'\nenable=all\\#d\n"

        val parts = lex(text, CommentLanguages.SHELLCHECKRC)

        assertThat(parts.comments).containsExactly("# a", "#b", "# c", "#d")
        assertThat(parts.strings).containsExactly("x # y", "z # w")
    }

    @Test
    fun `reads a comment of awk after code, but no hash in a string or a regular expression`() {
        val text = $$"/^#/ { next } # a\n$0 ~ /x#y/ && n = \"#\" / 2 # b\n"

        val parts = lex(text, CommentLanguages.AWK)

        assertThat(parts.comments).containsExactly("# a", "# b")
        assertThat(parts.strings).containsExactly("^#", "x#y", "#")
    }

    @Test
    fun `reads a comment of perl only where a line starts, so that the hash of an array or a pattern is code`() {
        val text = $$"# a\nmy $n = $#ARGV; s#x#y#; # b\n    # c\nprint \"\n# d\n\";\n"

        val parts = lex(text, CommentLanguages.PERL)

        assertThat(parts.comments).containsExactly("# a", "# c")
        assertThat(parts.strings).containsExactly("\n# d\n")
    }

    @Test
    fun `reads a comment of sed only where a line starts, so that a hash in a pattern is code`() {
        val parts = lex("# a\ns/#.*//\n  # b\n", CommentLanguages.SED)

        assertThat(parts.comments).containsExactly("# a", "# b")
        assertThat(parts.code.lines()[1]).isEqualTo("s/#.*//")
    }

    @Test
    fun `keeps a comment marker in a string literal as string content`() {
        val parts = lex("f(\"// a\") // b", kotlin)

        assertThat(parts.strings).containsExactly("// a")
        assertThat(parts.comments).containsExactly("// b")
        assertThat(parts.code).isEqualTo("f(\"    \")     ")
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("stringLiterals")
    fun `reads the contents of each form of string literal`(
        language: LanguageAdapter,
        text: String,
        strings: List<String>
    ) {
        assertThat(lex(text, language).strings).isEqualTo(strings)
    }

    @Test
    fun `ends a string literal of one line at the line break`() {
        val parts = lex("\"abc\nd", kotlin)

        assertThat(parts.strings).containsExactly("abc")
        assertThat(parts.code).isEqualTo("\"   \nd")
    }

    @Test
    fun `ends a string literal without interpolation at the line break`() {
        val parts = lex("x = 'ab\ny = 1", PythonLanguage())

        assertThat(parts.strings).containsExactly("ab")
        assertThat(parts.code).isEqualTo("x = '  \ny = 1")
    }

    @Test
    fun `blanks a name in backticks without counting it as a string literal`() {
        val parts = lex("fun `a b`() = 1", kotlin)

        assertThat(parts.strings).isEmpty()
        assertThat(parts.code).isEqualTo("fun `   `() = 1")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("regexLiterals")
    fun `reads a slash where an expression starts as a regular expression`(
        text: String,
        strings: List<String>
    ) {
        assertThat(lex(text, typescript).strings).isEqualTo(strings)
    }

    @Test
    fun `ends a regular expression at the line break`() {
        val parts = lex("x = /a\ny = 1", typescript)

        assertThat(parts.strings).containsExactly("a")
        assertThat(parts.code).isEqualTo("x = / \ny = 1")
    }

    @Test
    fun `does not read a regular expression in a language without them`() {
        assertThat(lex("x = /a/ + \"b\"", kotlin).strings).containsExactly("b")
    }

    companion object {
        @JvmStatic
        fun blockComments(): List<Arguments> =
            listOf(
                Arguments.of(KotlinLanguage(), "/* a /* b */ c */ d", "/* a /* b */ c */"),
                Arguments.of(SwiftLanguage(), "/* a /* b */ c */ d", "/* a /* b */ c */"),
                Arguments.of(CommentLanguages.APPLESCRIPT, "(* a (* b *) c *) d", "(* a (* b *) c *)"),
                Arguments.of(GoLanguage(), "/* a /* b */ c */ d", "/* a /* b */")
            )

        @JvmStatic
        fun stringLiterals(): List<Arguments> =
            listOf(
                Arguments.of(KotlinLanguage(), "f(\"a\\\"b\", 'c')", listOf("a\\\"b", "c")),
                Arguments.of(KotlinLanguage(), "f(\"\"\"C:\\\"\"\", \"\"\"a\nb\"\"\")", listOf("C:\\", "a\nb")),
                Arguments.of(KotlinLanguage(), "f(\"\"\"a \"\"\"\", \"b\")", listOf("a \"", "b")),
                Arguments.of(KotlinLanguage(), "f(\"\"\"\"v\": \"([^\"]+)\"\"\"\")", listOf("\"v\": \"([^\"]+)\"")),
                Arguments.of(KotlinLanguage(), "f(\"\"\"\"\"\", \"\"\"\"\"\"\")", listOf("", "\"")),
                Arguments.of(KotlinLanguage(), $$"f(\"\"\"${x}\"\"\"\"\"\")", listOf("", "\"\"\"")),
                Arguments.of(KotlinLanguage(), $$"f(\"\"\"${x}\"\"\"\", \"\")", listOf("", "\"", "")),
                Arguments.of(KotlinLanguage(), "f(\"a\\", listOf("a\\")),
                Arguments.of(KotlinLanguage(), "f(\"ab", listOf("ab")),
                Arguments.of(GoLanguage(), "f(`a\\`, \"b\")", listOf("a\\", "b")),
                Arguments.of(CommentLanguages.LUA, "f([[a\nb]], 'c')", listOf("a\nb", "c")),
                Arguments.of(CommentLanguages.LUA, "f([[a']], [===[b']===], 'c')", listOf("a'", "b'", "c")),
                Arguments.of(PythonLanguage(), "f('''a\nb''', \"\"\"c\\\"\"\"d\"\"\")", listOf("a\nb", "c\\\"\"\"d")),
                Arguments.of(PythonLanguage(), "x = '#'  # c", listOf("#")),
                Arguments.of(PythonLanguage(), "f(\"ab", listOf("ab")),
                Arguments.of(SwiftLanguage(), "f(#\"a\\\"#, \"b\")", listOf("a\\", "b")),
                Arguments.of(SwiftLanguage(), "f(#\"\"\"\na\"\"\"\n\"\"\"#)", listOf("\na\"\"\"\n")),
                Arguments.of(SwiftLanguage(), "f(##\"a \"# b\"##, \"#\")", listOf("a \"# b", "#")),
                Arguments.of(SwiftLanguage(), "f(##\"\"\"\na \"\"\"# b\n\"\"\"##)", listOf("\na \"\"\"# b\n")),
                Arguments.of(SwiftLanguage(), "f(#\"a\\#\"b\"#, #\"c\"#)", listOf("a\\#\"b", "c")),
                Arguments.of(SwiftLanguage(), "f(#\"x \\#(g(\"y\")) z\"#)", listOf("x ", "y", " z")),
                Arguments.of(SwiftLanguage(), "f(#\"a\nb\"#)", listOf("a", "#)")),
                Arguments.of(SwiftLanguage(), "#if DEBUG\nf(\"a\")\n#endif", listOf("a")),
                Arguments.of(CommentLanguages.APPLESCRIPT, "set a to \"b -- c\" -- d", listOf("b -- c")),
                Arguments.of(CommentLanguages.JQ, "\"a # b\" # c", listOf("a # b")),
                Arguments.of(CommentLanguages.JQ, "\"x \\(.a | \"y\") z\"", listOf("x ", "y", " z")),
                Arguments.of(CommentLanguages.JQ, "\"a\nb\\\"\" | .", listOf("a\nb\\\""))
            )

        @JvmStatic
        fun regexLiterals(): List<Arguments> =
            listOf(
                Arguments.of("/a b/.test(s)", listOf("a b")),
                Arguments.of(" /a/.test(s)", listOf("a")),
                Arguments.of("f(/a/, /b/)", listOf("a", "b")),
                Arguments.of("return /a/", listOf("a")),
                Arguments.of("x = /* c */ /a/", listOf("a")),
                Arguments.of("x = /a\\/b[/]c/ + 1", listOf("a\\/b[/]c")),
                Arguments.of("x = /a\\", listOf("a\\")),
                Arguments.of("x = /ab", listOf("ab")),
                Arguments.of("s.replace(/\"/g, \"'\")", listOf("\"", "'")),
                Arguments.of("a/b/c", emptyList<String>()),
                Arguments.of("x = a / b / c", emptyList<String>()),
                Arguments.of("x = (a) / b / c", emptyList<String>()),
                Arguments.of("x = areturn / b / c", emptyList<String>()),
                Arguments.of("s = name + /x/.source", listOf("x")),
                Arguments.of("i ++ / 2 / 3", emptyList<String>()),
                Arguments.of("n! / 2 / 3", emptyList<String>())
            )
    }
}

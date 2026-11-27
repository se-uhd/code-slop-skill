package de.seuhd.codeslop.cli.lang

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class LexerTest {
    private fun comments(
        language: String,
        text: String
    ): List<String> {
        val file = SourceFile("a", Languages.byId(language)!!, text)
        return file.comments.map { file.text.substring(it.range) }
    }

    @Test
    fun `Lua long brackets of any level delimit block comments and strings`() {
        val text =
            "--[==[\nA comment with ]] inside.\n]==]\nlocal s = [==[ a string with -- inside ]==]\n" +
                "local p = [=[ pattern [[ ]=]\n-- a comment after the pattern\nlocal t = a[b[1]]\n"

        assertThat(comments("lua", text))
            .containsExactly("--[==[\nA comment with ]] inside.\n]==]", "-- a comment after the pattern")
    }

    @Test
    fun `a TypeScript template keeps its interpolations, with comments and nested templates, apart from its text`() {
        val text =
            "const s = `value: \${/* inside */ 1}`;\nconst u = `\${`https://example.org`}`;\n" +
                "const v = `a \${f(`b \${c}`)} d`; // after\n"

        assertThat(comments("typescript", text)).containsExactly("/* inside */", "// after")
    }

    @Test
    fun `a slash after a non-null assertion or a postfix increment divides, and after a negation starts a regex`() {
        val text = "total! / n; // one\ni++ / 2; // two\nif (!/\\/\\//.test(s)) x(); // three\n"

        assertThat(comments("typescript", text)).containsExactly("// one", "// two", "// three")
    }

    @Test
    fun `a Swift interpolation holds strings of its own`() {
        val text = "let s = \"\\(prefix ?? \"https://example.org\")\" // after\n"

        assertThat(comments("swift", text)).containsExactly("// after")
    }

    @Test
    fun `a Kotlin template holds strings of its own`() {
        val text = "val s = \"\${map[\"https://example.org\"]}\" // after\nval t = \"\"\"\${\"//\"}\"\"\"\n"

        assertThat(comments("kotlin", text)).containsExactly("// after")
    }

    @Test
    fun `a here-string, a shift in arithmetic, and an ANSI-C string open no heredoc and hide no comment`() {
        val text =
            "cmd <<< \"yes\"\n# one\nmask=\$((1 << bits))\n# two\n((n <<= 1))\n# three\necho \$'it\\'s'\n# four\n"

        assertThat(comments("shell", text)).containsExactly("# one", "# two", "# three", "# four")
    }

    @Test
    fun `the body of a heredoc with a quoted or escaped delimiter is a string`() {
        val text = "cat <<\\END\n# not a comment\nEND\ncat <<'EOF'\n# neither\nEOF\n# a comment\n"

        assertThat(comments("shell", text)).containsExactly("# a comment")
    }

    @Test
import de.seuhd.codeslop.cli.lang.applescript.AppleScriptLanguage
import de.seuhd.codeslop.cli.lang.go.GoLanguage
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.lua.LuaLanguage
import de.seuhd.codeslop.cli.lang.python.PythonLanguage
import de.seuhd.codeslop.cli.lang.swift.SwiftLanguage
import de.seuhd.codeslop.cli.lang.typescript.TypeScriptLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class LexerTest {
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
        assertThat(parts.code).isEqualTo("a     \n     b")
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
        val parts = lex("--[[ a\nb ]] c -- d", LuaLanguage())

        assertThat(parts.comments).containsExactly("--[[ a\nb ]]", "-- d")
        assertThat(parts.code).isEqualTo("      \n     c     ")
    }

    @Test
    fun `reads a language without block comments`() {
        val parts = lex("# a\nx = '/* b */'", PythonLanguage())

        assertThat(parts.comments).containsExactly("# a")
        assertThat(parts.strings).containsExactly("/* b */")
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
    fun `reads no regular expression in a language without them`() {
        assertThat(lex("x = /a/ + \"b\"", kotlin).strings).containsExactly("b")
    }

    companion object {
        @JvmStatic
        fun blockComments(): List<Arguments> =
            listOf(
                Arguments.of(KotlinLanguage(), "/* a /* b */ c */ d", "/* a /* b */ c */"),
                Arguments.of(SwiftLanguage(), "/* a /* b */ c */ d", "/* a /* b */ c */"),
                Arguments.of(AppleScriptLanguage(), "(* a (* b *) c *) d", "(* a (* b *) c *)"),
                Arguments.of(GoLanguage(), "/* a /* b */ c */ d", "/* a /* b */")
            )

        @JvmStatic
        fun stringLiterals(): List<Arguments> =
            listOf(
                Arguments.of(KotlinLanguage(), "f(\"a\\\"b\", 'c')", listOf("a\\\"b", "c")),
                Arguments.of(KotlinLanguage(), "f(\"\"\"C:\\\"\"\", \"\"\"a\nb\"\"\")", listOf("C:\\", "a\nb")),
                Arguments.of(KotlinLanguage(), "f(\"a\\", listOf("a\\")),
                Arguments.of(KotlinLanguage(), "f(\"ab", listOf("ab")),
                Arguments.of(GoLanguage(), "f(`a\\`, \"b\")", listOf("a\\", "b")),
                Arguments.of(LuaLanguage(), "f([[a\nb]], 'c')", listOf("a\nb", "c")),
                Arguments.of(PythonLanguage(), "f('''a\nb''', \"\"\"c\\\"\"\"d\"\"\")", listOf("a\nb", "c\\\"\"\"d")),
                Arguments.of(PythonLanguage(), "x = '#'  # c", listOf("#")),
                Arguments.of(SwiftLanguage(), "f(#\"a\\\"#, \"b\")", listOf("a\\", "b")),
                Arguments.of(SwiftLanguage(), "f(#\"\"\"\na\"\"\"\n\"\"\"#)", listOf("\na\"\"\"\n")),
                Arguments.of(AppleScriptLanguage(), "set a to \"b -- c\" -- d", listOf("b -- c"))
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
                Arguments.of("x = areturn / b / c", emptyList<String>())
            )
    }
}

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
            $$"const s = `value: ${/* inside */ 1}`;\nconst u = `${`https://example.org`}`;\n" +
                $$"const v = `a ${f(`b ${c}`)} d`; // after\n"

        assertThat(comments("typescript", text)).containsExactly("/* inside */", "// after")
    }

    @Test
    fun `an interpolation ends at the bracket that matches its braces`() {
        val typescript = $$"const s = `${ {a: 1}.a } // text`; // after\n"
        val kotlin = $$"val s = \"${listOf(1).map { it }} // text\" // after\n"

        assertThat(comments("typescript", typescript) + comments("kotlin", kotlin))
            .containsExactly("// after", "// after")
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
        val text = $$"val s = \"${map[\"https://example.org\"]}\" // after\nval t = \"\"\"${\"//\"}\"\"\"\n"

        assertThat(comments("kotlin", text)).containsExactly("// after")
    }

    @Test
    fun `a Kotlin raw string ends at the last three quotes of a run, as in the patterns of an attribute`() {
        val text =
            "val s = \"\"\"a \"\"\"\"; f() // one\n" +
                "val d = Regex(\"\"\"d=\"([^\"]+)\"\"\"\").find(svg) // two\n" +
                "version(\"p.json\", \"\"\"\"version\": \"([^\"]+)\"\"\"\") // three\n" +
                "val q = Regex(\"\"\"\"[^\"]*\"\"\"\") // four\n" +
                $$"val t = \"\"\"${\"x\"}\"\"\"\" // five\n"

        assertThat(comments("kotlin", text)).containsExactly("// one", "// two", "// three", "// four", "// five")
    }

    @Test
    fun `a Kotlin string with an interpolation prefix interpolates only a run of as many dollars`() {
        val text = $$$"val a = $$\"${\" // one\nval b = $$\"\"\"$${f(\"//\")} ${c} $$d $e\"\"\" // two\n"

        val file = SourceFile("a.kt", Languages.byId("kotlin")!!, text)

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("// one", "// two")
        assertThat(file.strings.map { file.text.substring(it.range) })
            .containsExactly($$"${", "", "//", $$" ${c} ", $$" $e")
    }

    @Test
    fun `the patterns of an SVG of a model of campus end where Kotlin ends them`() {
        val text =
            "val PATH = Regex(\"\"\"<path\\b[^>]*\\bd=\"([^\"]+)\"\"\"\") // one\n" +
                "val POLYGON = Regex(\"\"\"<polygon\\b[^>]*\\bpoints=\"([^\"]+)\"\"\"\") // two\n" +
                "val ATTRIBUTE = Regex(\"\"\"([\\w-]+)=\"([^\"]*)\"\"\"\") // three\n"

        val file = SourceFile("a.kt", Languages.byId("kotlin")!!, text)

        assertThat(file.comments.map { file.text.substring(it.range) }).containsExactly("// one", "// two", "// three")
        assertThat(file.strings.map { file.text.substring(it.range) }).containsExactly(
            "<path\\b[^>]*\\bd=\"([^\"]+)\"",
            "<polygon\\b[^>]*\\bpoints=\"([^\"]+)\"",
            "([\\w-]+)=\"([^\"]*)\""
        )
    }

    @Test
    fun `a Swift raw string closes only with as many hashes as it opens with`() {
        val text =
            "let a = ##\"a \"# // not a comment\"## // one\n" +
                "let b = ##\"\"\"\n\"\"\"# // not either\n\"\"\"## // two\n" +
                "let c = #\"\\#(f(\"x\")) // no\"# // three\n"

        assertThat(comments("swift", text)).containsExactly("// one", "// two", "// three")
    }

    @Test
    fun `a here-string, a shift in arithmetic, and an ANSI-C string do not open a heredoc or hide a comment`() {
        val text =
            "cmd <<< \"yes\"\n# one\nmask=$((1 << bits))\n# two\n((n <<= 1))\n# three\necho $'it\\'s'\n# four\n"

        assertThat(comments("shell", text)).containsExactly("# one", "# two", "# three", "# four")
    }

    @Test
    fun `the body of a heredoc with a quoted or escaped delimiter is a string`() {
        val text = "cat <<\\END\n# not a comment\nEND\ncat <<'EOF'\n# neither\nEOF\n# a comment\n"

        assertThat(comments("shell", text)).containsExactly("# a comment")
    }
}

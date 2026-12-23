package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The function bodies in a file, found with the settings of the comment profile of its language: the start of a
 * function, the type braces, the body delimiters, and the body brackets. A body runs from the line after its opening
 * bracket or delimiter to the line of its closing one.
 */
class FunctionBodiesTest {
    private fun bodies(
        language: String,
        text: String
    ): List<IntRange> {
        val syntax = CommentSyntax.of(language, emptyList())
        val file = SourceFile("a", checkNotNull(Languages.byId(language)), text)
        return FunctionBodies(
            checkNotNull(syntax.functionLead),
            syntax.typeBraces,
            syntax.bodyDelimiters,
            syntax.bodyBrackets
        ).lines(file)
    }

    @Test
    fun `a result type with braces after a blank or a tab comes before the body`() {
        val go =
            "package p\n\nfunc F() struct {} {\n\treturn struct{}{}\n}\n\n" +
                "func G() interface\t{} {\n\treturn nil\n}\n"

        assertThat(bodies("go", go)).containsExactly(4..5, 8..9)
    }

    @Test
    fun `a signature at the end of the file, after a word or a blank, has no body`() {
        assertThat(bodies("go", "package p\n\nfunc F")).isEmpty()
        assertThat(bodies("go", "package p\n\nfunc F ")).isEmpty()
        assertThat(bodies("go", "package p\n\nfunc F() {\n\treturn\n")).isEmpty()
        assertThat(bodies("shell", "#!/bin/sh\nrun()")).isEmpty()
    }

    @Test
    fun `a shell function has a body after its name and parentheses, also with a blank between them`() {
        val script = "run( ) {\n    true\n}\nfunction work {\n    true\n}\nfunction other() {\n    true\n}\n"

        assertThat(bodies("shell", script)).containsExactly(2..3, 5..6, 8..9)
    }

    @Test
    fun `a shell function has a body in a subshell or on a later line, and a test of Bats has one too`() {
        val script =
            $$"run() (\n    case $1 in (a) true ;; esac\n)\nwork()\n{\n    true\n}\nfunction other (\n    true\n)\n" +
                "@test \"the (first) test\" {\n    true\n}\n"

        assertThat(bodies("shell", script)).containsExactly(2..3, 6..7, 9..10, 12..13)
    }

    @Test
    fun `a definition of jq has a body from its colon to the semicolon after those of the definitions in it`() {
        val jq =
            "def a: 1;\n" +
                $$"def b($x; f):\n    def c: [f, (1; 2)];\n    reduce .[] as $y (0; . + $y)\n    | {d: c};\n" +
                $$"def e:\n    .def as $v | $def | \"g; h\";\n"

        assertThat(bodies("jq", jq)).containsExactly(IntRange.EMPTY, 3..5, IntRange.EMPTY, 7..7)
    }

    @Test
    fun `a definition of jq without its semicolon or its colon has no body`() {
        assertThat(bodies("jq", "def a: 1 |\n    2\n")).isEmpty()
        assertThat(bodies("jq", "def a\n")).isEmpty()
    }
}

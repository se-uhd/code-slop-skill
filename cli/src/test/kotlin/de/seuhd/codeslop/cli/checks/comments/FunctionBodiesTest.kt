package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * The bodies of the functions of a file, found with the start of a function and the type braces of the comment profile
 * of its language. A body runs from the line after its opening brace to the line of its closing brace.
 */
class FunctionBodiesTest {
    private fun bodies(
        language: String,
        text: String
    ): List<IntRange> {
        val syntax = CommentSyntax.of(language, emptyList())
        val file = SourceFile("a", checkNotNull(Languages.byId(language)), text)
        return FunctionBodies(checkNotNull(syntax.functionLead), syntax.typeBraces).lines(file)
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
        assertThat(bodies("shell", "run() (\n    true\n)\n")).isEmpty()
    }
}

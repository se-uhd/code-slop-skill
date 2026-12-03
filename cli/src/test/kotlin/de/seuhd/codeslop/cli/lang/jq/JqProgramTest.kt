package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** The parts of a program of jq: its directives, its definitions, the names that it calls, and its last output. */
class JqProgramTest {
    private fun program(
        text: String,
        offset: Int = 0
    ) = JqProgram(SourceFile("x.jq", JqLanguage(), text), offset)

    @Test
    fun `reads the modules that include and import load, but not the data of an import`() {
        val program =
            program(
                """
                module {name: "x"};
                include "mac-report";
                import "lib/versions" as v {search: "./"};
                import "feeds" as ${'$'}feeds;
                v::cycles
                """.trimIndent()
            )

        assertThat(program.loads).containsExactly(
            JqProgram.Load("mac-report", null),
            JqProgram.Load("lib/versions", "v")
        )
    }

    @Test
    fun `names the definitions before the main expression, also with parameters and inner definitions`() {
        val module =
            program(
                """
                # The schema.
                def SCHEMA: 3;
                def text(${'$'}pattern; ${'$'}max): def inner: 1; select(length <= ${'$'}max) | inner;
                def kept(f; ${'$'}max): [.[] | [f] | select(length == 1) | .[0]] | .[0:${'$'}max];
                """.trimIndent()
            )

        assertThat(module.names).containsExactly("SCHEMA", "text", "kept")
        assertThat(module.result.isEmpty()).isTrue()
    }

    @Test
    fun `calls the names of the filter, not a field, a key, a format, a variable, a keyword, or a definition`() {
        val text =
            "include \"m\"; import \"n\" as n; def own: 1; .report | {verb: report, sections} | @csv | " +
                "\$x | n::versions | if summary then own else empty end"
        val program = program(text, offset = 100)

        assertThat(program.calls.map { it.name to it.alias }).containsExactly(
            "report" to null,
            "versions" to "n",
            "summary" to null,
            "own" to null,
            "empty" to null
        )
        assertThat(program.calls.first().offset).isEqualTo(100 + text.indexOf("report,"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "\"x\" as \$x | \$x == \$x",
            ". == .",
            "include \"m\"; (.a + 1 <= .a + 1)",
            ".items[] | .id >= .id",
            "def f: . | 1; f == f",
            ".a | def g: . | .; g == g",
            "if .a then 1 else 2 end == if .a then 1 else 2 end",
            "1, \"a \\(.x)\" == \"a \\(.x)\""
        ]
    )
    fun `tells a last output that compares an expression with itself`(filter: String) {
        assertThat(program(filter).comparesWithItself).isTrue()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            ".a == .b",
            "\$x == \$x and .ok",
            "\$x == \$x or .ok",
            "\$x == \$x // false",
            ".a |= . == .",
            ".a = (. == .)",
            "\$x == \$x, false",
            "\$x == \$x | not",
            "\$x != \$x",
            ". == . == .",
            "input == input",
            "now >= now",
            "== .",
            "include \"m\";"
        ]
    )
    fun `tells a last output that is no comparison of an expression with itself`(filter: String) {
        assertThat(program(filter).comparesWithItself).isFalse()
    }
}

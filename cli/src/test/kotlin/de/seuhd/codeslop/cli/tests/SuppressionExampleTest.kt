package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SuppressionExampleTest {
    @TempDir
    lateinit var root: Path

    private val plain = SuppressionExample(Config.EMPTY)

    private fun error(
        path: String,
        rule: String
    ) = ScanIssue(path, 1, rule, Severity.ERROR, "")

    @Test
    fun `takes the example from the first error that is no error of a suppression comment`() {
        val lines = plain.lines(root, listOf(error("a.kt", "suppression-comment"), error("a.kt", "neverfail-test")))

        assertThat(lines).anyMatch { "// ${plain.directive("neverfail-test")}" in it }.noneMatch {
            plain.directive("suppression-comment") in
                it
        }
        assertThat(lines).anyMatch { "// ${plain.directive()}" in it }
    }

    @Test
    fun `shows only the form of a suppression comment when every error is an error of a suppression comment`() {
        val lines =
            plain.lines(root, listOf(error("a.kt", "suppression-comment"), error("b.kt", "suppression-comment")))

        assertThat(OutputRows.kinds(lines.joinToString("\n"))).containsExactly("suppression-comment-example")
        assertThat(lines).singleElement().asString().contains("// ${plain.directive()}")
    }

    @Test
    fun `shows the form of the suppression comment that the repository requires, per comment marker`() {
        val adr = SuppressionExample(Config(mapOf("suppressions" to mapOf("after" to listOf("ADR-\\d{3} ")))))

        val lines = adr.lines(root, listOf(error("a.kt", "suppression-comment"), error("t.bats", "fixed-wait")))

        assertThat(adr.directive()).startsWith("ADR-NNN ").contains("<rule ID>")
        assertThat(lines).hasSize(2)
        assertThat(lines[0]).contains("// ${adr.directive()}")
        assertThat(lines[1]).contains("# ${adr.directive("fixed-wait")}")
    }

    @Test
    fun `does not show a form of a suppression comment after errors of other rules`() {
        val lines = plain.lines(root, listOf(error("a.kt", "fixed-wait")))

        assertThat(lines)
            .singleElement()
            .asString()
            .contains("// ${plain.directive("fixed-wait")}")
            .doesNotContain("<rule ID>")
    }

    @Test
    fun `takes the comment marker of a script without an extension from the language of its shebang`() {
        root.resolve("check").toFile().writeText("#!/usr/bin/env lua\n")

        val lines = plain.lines(root, listOf(error("check", "fixed-wait")))

        assertThat(lines).singleElement().asString().contains("-- ${plain.directive("fixed-wait")}")
    }
}

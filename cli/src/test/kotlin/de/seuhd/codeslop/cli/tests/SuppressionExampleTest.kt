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
        val errors = listOf("suppression-comment", "neverfail-test", "fixed-wait").map { error("a.kt", it) }

        val lines = plain.lines(root, errors)

        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(lines).satisfiesExactly(
            { assertThat(it).contains("// code-slop: allow neverfail-test <reason>") },
            { assertThat(it).contains("// code-slop: allow <rule ID> <reason>") }
        )
    }

    @Test
    fun `shows only the form of a suppression comment when every error is an error of a suppression comment`() {
        val lines =
            plain.lines(root, listOf(error("a.kt", "suppression-comment"), error("b.kt", "suppression-comment")))

        assertThat(OutputRows.kinds(lines.joinToString("\n"))).containsExactly("suppression-comment-example")
        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(lines).singleElement().asString().contains("// code-slop: allow <rule ID> <reason>")
    }

    @Test
    fun `shows the form of the suppression comment that the repository requires, per comment marker`() {
        val adr = SuppressionExample(Config(mapOf("suppressions" to mapOf("after" to listOf("ADR-\\d{3} ")))))

        val lines = adr.lines(root, listOf(error("a.kt", "suppression-comment"), error("t.bats", "fixed-wait")))

        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment after a pattern
        assertThat(lines).satisfiesExactly(
            { assertThat(it).contains("// ADR-NNN code-slop: allow <rule ID> <reason>") },
            { assertThat(it).contains("# ADR-NNN code-slop: allow fixed-wait <reason>") }
        )
    }

    @Test
    fun `does not show a form of a suppression comment after errors of other rules`() {
        val lines = plain.lines(root, listOf(error("a.kt", "fixed-wait")))

        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(lines)
            .singleElement()
            .asString()
            .contains("// code-slop: allow fixed-wait <reason>")
            .doesNotContain("<rule ID>")
    }

    @Test
    fun `takes the comment marker of a script without an extension from the language of its shebang`() {
        root.resolve("check").toFile().writeText("#!/usr/bin/env lua\n")

        val lines = plain.lines(root, listOf(error("check", "fixed-wait")))

        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(lines).singleElement().asString().contains("-- code-slop: allow fixed-wait <reason>")
    }
}

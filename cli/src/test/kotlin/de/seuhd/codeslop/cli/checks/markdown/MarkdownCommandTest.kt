package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

/** `check-markdown` through the command line, with the configuration file and the ADR template of the repository. */
class MarkdownCommandTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `check-markdown reports the rows of the changelog and of the records in the folder of the template`() {
        val repository =
            Repository(work.resolve("repo")).also {
                it.write("code-slop.toml", "[rules.architecture-decision-record]\nmin-options = 0\n")
                it.write("README.md", "# Readme\n\nText.\n")
                it.write("CHANGELOG.md", "# Notes\n\n## [Unreleased]\n\n### Added\n\n- a\n")
                it.write("docs/adr/template.md", "# Title\n\n## Context\n")
                it.write("docs/adr/001-a.md", "# A\n\n## Context\n")
                it.write("docs/adr/003-c.md", "# C\n\n## Context\n")
            }
        val err = ByteArrayOutputStream()
        val input = ByteArrayInputStream(ByteArray(0))
        val terminal = Terminal(PrintStream(ByteArrayOutputStream()), PrintStream(err), repository.root, input)

        val code = Cli(terminal).run(listOf("check-markdown", "--root", repository.root.toString()))

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(
            err.toString().lines().mapNotNull {
                ROW
                    .find(it)
                    ?.groupValues
                    ?.drop(1)
                    ?.joinToString(" ")
            }
        ).containsExactlyInAnyOrder("CHANGELOG.md:1 wrong-title", "docs/adr skipped-adr-number")
    }

    private companion object {
        val ROW = Regex("""^(\S+?): \[([a-z-]+)] """)
    }
}

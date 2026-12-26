package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

/**
 * `check-comments` through the command line: with one rule in `[comments] rules`, it reports only the rows of that
 * rule, and by default the rows of every rule.
 */
class CommentRulesCommandTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).also {
            it.write("docs/adr/001-a-decision.md", "# A decision\n")
            it.write("a.sh", SCRIPT)
            it.write("lib/common.sh", "# shellcheck shell=bash\n\nwarn() { echo \"$*\"; }\n")
        }
    }

    private data class Row(
        val place: String,
        val message: String
    )

    private fun run(toml: String): Pair<Int, List<Row>> {
        repository.write("code-slop.toml", toml)
        val err = ByteArrayOutputStream()
        val input = ByteArrayInputStream(ByteArray(0))
        val terminal = Terminal(PrintStream(ByteArrayOutputStream()), PrintStream(err), repository.root, input)
        val code = Cli(terminal).run(listOf("check-comments", "--root", repository.root.toString()))
        val rows = err.toString().lines().mapNotNull { ROW.find(it) }
        return code to rows.map { Row("${it.groupValues[1]} ${it.groupValues[2]}", it.groupValues[3]) }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "comment-is-a-reference, a.sh:6 comment-that-is-not-a-reference, references",
        "short-reference, a.sh:8 long-reference, max-reference-lines",
        "short-doc-comment, a.sh:1 long-doc-comment, max-doc-lines",
        "contract-has-doc-comment, lib/common.sh:3 contract-without-doc-comment, rules",
        "short-comment-lines, a.sh:13 long-comment-line, max-line-length"
    )
    fun `one rule in the comment table reports only the rows of that rule, each with the setting that changes it`(
        rule: String,
        row: String,
        setting: String
    ) {
        val [code, rows] = run(TOML + "rules = [\"$rule\"]\n")

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(rows.map { it.place }).containsExactly(row)
        assertThat(valuesIn(rows.single().message, SETTINGS)).containsExactly(setting)
    }

    @Test
    fun `check-comments reports the rows of every rule`() {
        val [code, rows] = run(TOML)

        assertThat(code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(rows.map { it.place }).containsExactlyInAnyOrder(
            "a.sh:1 long-doc-comment",
            "a.sh:6 comment-that-is-not-a-reference",
            "a.sh:8 long-reference",
            "a.sh:13 long-comment-line",
            "lib/common.sh:3 contract-without-doc-comment"
        )
    }

    private companion object {
        val ROW = Regex("""^(\S+:\d+): \[([a-z-]+)] (.*)""")
        val SETTINGS = listOf("references", "max-reference-lines", "max-doc-lines", "rules", "max-line-length")
        const val TOML = "[comments]\nlanguages = [\"shell\"]\nmax-doc-lines = 2\nmax-line-length = 60\n"
        const val SCRIPT =
            $$"""
            #!/bin/sh
            # Line one of the doc.
            # Line two of the doc.
            # Line three of the doc.
            NAME=value
            # A plain comment.
            echo "$NAME"
            # ADR-001 the first line
            # of a reference with
            # four lines in all
            # here.
            echo there
            echo done # ADR-001 a reference after code that is longer than the limit
            """.trimIndent() + "\n"
    }
}

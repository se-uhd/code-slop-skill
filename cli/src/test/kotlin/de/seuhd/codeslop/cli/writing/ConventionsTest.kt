package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The rules that state a convention of ai-slop, such as sentence case, give candidates until the configuration of a
 * repository names them in `[writing] conventions`, and then they fail as the other deterministic rules do.
 */
class ConventionsTest {
    @TempDir
    private lateinit var dir: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    private val text =
        Sources.markdown("a.md", "## Running The Tests Locally\n\nThe caller need not close the stream.".lines())

    @Test
    fun `a convention gives candidates by default and fails in a repository that follows it`() {
        val plain = WritingChecks(config("[writing]\nkinds = ['doc']\n"), dir)
        val following =
            WritingChecks(
                config("[writing]\nkinds = ['doc']\nconventions = ['sentence-case-headings', 'no-stock-phrases']\n"),
                dir
            )
        val catalog = WritingRule.of(Catalog.bundled).filter { it.convention != null }

        assertThat(plain.violations(text)).isEmpty()
        assertThat(following.violations(text).map { it.line }).containsExactly(1, 3)
        assertThat(catalog.map { it.id }).containsExactly("sentence-case-headings", "no-stock-phrases")
        assertThat(
            Writing(WritingRule.of(Catalog.bundled)).findings(text, Detection.entries.toSet()).map {
                it.rule to it.candidate
            }
        ).containsExactly("sentence-case-headings" to true, "no-stock-phrases" to true)
    }

    @Test
    fun `the report marks a convention as a candidate unless the repository follows it`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("a.md", "## Running The Tests Locally\n")

        fun report(toml: String) =
            WritingReport(repository.root, config(toml))
                .findings(setOf(TextKind.DOC), null, null, null, candidates = true)
                .map { it.rule to it.candidate }

        assertThat(report("")).containsExactly("sentence-case-headings" to true)
        assertThat(
            report("[writing]\nconventions = ['sentence-case-headings']\n")
        ).containsExactly("sentence-case-headings" to false)
    }

    @Test
    fun `a convention that names no convention rule, an unknown rule, or no list is a problem`() {
        fun problems(toml: String) = WritingChecks(config("[writing]\n$toml"), dir).problems

        assertThat(problems("conventions = ['no-typographic-characters']\n")).singleElement().matches {
            "no-typographic-characters" in
                it
        }
        assertThat(problems("conventions = ['W99']\n")).singleElement().matches { "W99" in it }
        assertThat(problems("conventions = 'sentence-case-headings'\n")).hasSize(1)
        assertThat(problems("conventions = ['sentence-case-headings', 'no-stock-phrases']\n")).isEmpty()
    }
}

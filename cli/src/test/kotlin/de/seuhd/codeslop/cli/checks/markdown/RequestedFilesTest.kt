package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** check-markdown on changed files also reports the findings of the folder of the records that they belong to. */
class RequestedFilesTest {
    @TempDir
    private lateinit var dir: Path

    @Test
    fun `a changed record brings the findings of its folder, and the template the findings of every record`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("adr/template.md", "# Title\n\n## Context\n")
        repository.write("adr/001-a.md", "# A\n\n## Context\n\nText.\n")
        repository.write("adr/003-c.md", "C\n\n## Context\n\nText.\n")
        repository.write("README.md", "# Readme\n")
        val config = Config(Toml.parse("[rules.architecture-decision-record]\ntemplate = \"adr/template.md\"\n"))
        val paths = { changed: String ->
            val request = CheckRequest(repository.root, config, CheckTarget.Files(listOf(Path.of(changed))))
            MarkdownCheck().check(request).issues.map { it.path }
        }

        assertThat(paths("adr/001-a.md")).containsExactly("adr")
        assertThat(paths("adr/template.md")).containsExactly("adr/003-c.md", "adr")
        assertThat(paths("README.md")).isEmpty()
    }

    @Test
    fun `reads a record that Git ignores only when a call names it, with the records beside it on disk`() {
        val repository = Repository(dir.resolve("repo"))
        val superseded = "# A\n\n## Status\n\nSuperseded by [ADR-002](002-b.md)\n\n## Context\n\nText.\n"
        repository.write(".gitignore", "adr/0*\n")
        repository.write("adr/template.md", "# Title\n\n## Status\n\nAccepted/Superseded by ADR-001\n\n## Context\n")
        repository.write("adr/001-a.md", superseded)
        repository.write("adr/002-b.md", "B\n\n## Status\n\nAccepted\n\n## Context\n\nText.\n")
        repository.write("adr/004-d.md", superseded)
        val config = Config(Toml.parse("[rules.architecture-decision-record]\ntemplate = \"adr/template.md\"\n"))
        val findings = { given: List<String> ->
            val request = CheckRequest(repository.root, config, CheckTarget.Files(given.map(Path::of)))
            MarkdownCheck()
                .check(request)
                .issues
                .filter { it.path != "CHANGELOG.md" }
                .map { it.path to it.kind }
        }

        assertThat(findings(emptyList())).isEmpty()
        assertThat(findings(listOf("adr/001-a.md"))).containsExactly("adr" to "skipped-adr-number")
        assertThat(findings(listOf("adr/002-b.md")))
            .containsExactly("adr/002-b.md" to "wrong-title", "adr" to "skipped-adr-number")
        assertThat(findings(listOf("adr/003-gone.md"))).isEmpty()
    }
}

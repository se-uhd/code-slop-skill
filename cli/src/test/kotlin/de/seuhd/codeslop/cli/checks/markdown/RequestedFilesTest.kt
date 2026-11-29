package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The violations of check-markdown for a list of changed files, which also name the files that a file belongs to. */
class RequestedFilesTest {
    @TempDir
    private lateinit var dir: Path

    @Test
    fun `a changed file brings the violations of the files that count with it and of its folder`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write(
            "config/markdown/limits.yml",
            "files:\n  - glob: \"notes/*.md\"\n    maxLinesTogether: 3\n    source: \"t\"\n" +
                "  - path: adr/template.md\n    source: \"t\"\n" +
                "  - glob: \"adr/0*.md\"\n    adr:\n      template: adr/template.md\n    source: \"t\"\n" +
                "  - glob: \"*.md\"\n    source: \"t\"\n"
        )
        repository.write("notes/a.md", "# A\n\nText.\n")
        repository.write("notes/b.md", "# B\n\nText.\n")
        repository.write("adr/template.md", "# Title\n\n## Context\n")
        repository.write("adr/001-a.md", "# A\n\n## Context\n\nText.\n")
        repository.write("adr/003-c.md", "# C\n\n## Context\n\nText.\n")
        repository.write("README.md", "# Readme\n")
        val paths = { changed: String ->
            val request = CheckRequest(repository.root, Config.EMPTY, CheckTarget.Files(listOf(Path.of(changed))))
            MarkdownCheck().check(request).violations.map { it.path }
        }

        assertThat(paths("notes/b.md")).containsExactly("notes/a.md and notes/b.md")
        assertThat(paths("adr/003-c.md")).containsExactly("adr")
        assertThat(paths("README.md")).isEmpty()
    }
}

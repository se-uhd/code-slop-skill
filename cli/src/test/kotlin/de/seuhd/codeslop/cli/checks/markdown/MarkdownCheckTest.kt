package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.valuesIn
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

class MarkdownCheckTest {
    @TempDir
    private lateinit var dir: Path

    private val repository by lazy { GitRepository.init(dir.resolve("repo")) }

    private fun check(
        root: Path = repository.root,
        toml: String = "",
        files: List<String> = emptyList()
    ): CheckResult {
        val target = CheckTarget.Files(files.map { Path.of(it) })
        return MarkdownCheck().check(CheckRequest(root, Config(Toml.parse(toml)), target))
    }

    private fun rows(result: CheckResult): List<String> =
        result.issues.map { listOfNotNull(it.path, it.line).joinToString(":") + " " + it.kind }

    @Test
    fun `a file named by an absolute path through a symbolic link reports its findings`() {
        repository.write("CHANGELOG.md", "# Notes\n")
        val alias = Files.createSymbolicLink(dir.resolve("alias"), repository.root.toRealPath())

        val result = check(files = listOf(alias.resolve("CHANGELOG.md").toString()))

        assertThat(rows(result)).containsExactly("CHANGELOG.md:1 wrong-title")
    }

    @Test
    fun `a record with its extension in capitals counts, as the hooks read it, also outside a Git repository`() {
        repository.write("doc/adr/template.md", "# Title\n")
        repository.write("doc/adr/001-one.MD", "# One\n")
        val plain = Files.createDirectories(dir.resolve("plain/doc/adr"))
        Files.writeString(plain.resolve("template.md"), "# Title\n")
        Files.writeString(plain.resolve("001-one.MD"), "# One\n")

        val tracked = check()
        val untracked = check(dir.resolve("plain"))

        assertThat(listOf(tracked, untracked)).allSatisfy {
            assertThat(rows(it)).containsExactly("doc/adr/001-one.MD wrong-file-name")
        }
    }

    @Test
    fun `an edit of the ADR template reports the ADRs that it breaks`() {
        repository.write(
            "doc/adr/template.md",
            "# Title\n\n## Decision Metadata\n\n### Status\n\nProposed/Accepted\n\n## Context\n\n## Risks\n"
        )
        repository.write("doc/adr/001-a-decision.md", "# A decision\n\n## Context\n\nThe context.\n")

        val result = check(files = listOf("doc/adr/template.md"))

        assertThat(result.issues.map { it.path }).contains("doc/adr/001-a-decision.md")
    }

    @Test
    fun `without a template, the check reads no record, and template names the folder of the records`() {
        repository.write("doc/adr/001-one.md", "One\n")
        repository.write("decisions/form.md", "# Title\n")
        repository.write("decisions/001-one.md", "One\n")
        repository.write("decisions/notes.md", "Notes\n")

        val defaults = check()
        val named = check(toml = "[rules.architecture-decision-record]\ntemplate = \"decisions/form.md\"\n")

        assertThat(defaults.issues).isEmpty()
        assertThat(rows(named)).containsExactly("decisions/001-one.md wrong-title")
    }

    @Test
    fun `the template is template-md in the first folder of records that holds one`() {
        repository.write("docs/adr/notes.md", "Notes\n")
        repository.write("doc/adr/template.md", "# Title\n")
        repository.write("doc/adr/001-one.md", "One\n")

        assertThat(rows(check())).containsExactly("doc/adr/001-one.md wrong-title")
    }

    @Test
    fun `a template that names no file, a template outside the repository, and an option of the wrong type fail`() {
        repository.write("doc/adr/template.md", "# Title\n")
        val table = "[rules.architecture-decision-record]\n"

        val missing = check(toml = "${table}template = \"doc/adr/missing.md\"\n")
        val outside = check(toml = "${table}template = \"../template.md\"\n")
        val typed = check(toml = "${table}min-options = \"2\"\n")

        val results = listOf(missing, outside, typed)
        val failures = results.map { it.failures.single() }
        val key = "[rules.architecture-decision-record]"
        assertThat(OutputRows.kinds(failures.joinToString("\n")))
            .containsExactly("invalid-setting", "unsafe-path", "invalid-setting")
        assertThat(failures.map { valuesIn(it, key, "template", "doc/adr/missing.md", "min-options", "\"2\"") })
            .containsExactly(
                listOf(key, "template", "doc/adr/missing.md"),
                listOf(key, "template"),
                listOf(key, "min-options", "\"2\"")
            )
        assertThat(results.map { it.exitCode }).containsOnly(CheckResult.EXIT_FAILURE)
    }

    @ParameterizedTest
    @ValueSource(strings = ["\"generated/**\"", "[\"generated/**\", 1]", "{ path = \"generated/**\" }"])
    fun `an exclude that is no array of globs is a failure of the check`(value: String) {
        val result = check(toml = "[markdown]\nexclude = $value\n")

        assertThat(result.failures).singleElement().asString().startsWith("[invalid-setting] ")
    }

    @Test
    fun `with files, only their findings count, and a range of commits checks every file`() {
        repository.write("CHANGELOG.md", "# Notes\n")
        repository.write("doc/adr/template.md", "# Title\n")
        repository.write("doc/adr/001-one.md", "One\n")
        val request = CheckRequest(repository.root, Config.EMPTY, CheckTarget.Commits("HEAD"))

        val relative = check(files = listOf("./CHANGELOG.md"))
        val absolute = check(files = listOf(repository.root.resolve("doc/adr/001-one.md").toString()))
        val commits = MarkdownCheck().check(request)

        assertThat(rows(relative)).containsExactly("CHANGELOG.md:1 wrong-title")
        assertThat(rows(absolute)).containsExactly("doc/adr/001-one.md wrong-title")
        assertThat(rows(commits)).containsExactly("CHANGELOG.md:1 wrong-title", "doc/adr/001-one.md wrong-title")
    }

    @Test
    fun `a file in a folder keeps the finding of the folder, such as the numbers of its ADRs`() {
        repository.write("doc/adr/template.md", "# Title\n\n## Decision Metadata\n\n### Status\n\nAccepted\n")
        repository.write("doc/adr/001-one.md", "# One\n")
        repository.write("doc/adr/003-three.md", "# Three\n")

        val result = check(files = listOf("doc/adr/003-three.md"))

        assertThat(result.issues.map { it.path }.distinct()).containsExactly("doc/adr/003-three.md", "doc/adr")
    }

    @Test
    fun `a continuation after a blank line and the bullets of an ADR pass, and an invalid status fails`() {
        repository.write("CHANGELOG.md", "# Changelog\n\n## [Unreleased]\n\n### Added\n\n- one\n\n  two\n")
        repository.write("doc/adr/template.md", ADR_TEMPLATE)
        repository.write("doc/adr/001-one.md", ADR.replace("Accepted", "Approved"))

        val result = check(toml = "[rules.architecture-decision-record]\nmin-options = 1\n")

        assertThat(rows(result)).containsExactly("doc/adr/001-one.md unknown-status")
        assertThat(result.issues.single().message).contains("Proposed/Accepted")
    }

    @Test
    fun `min-options and max-options bound the considered options of a record`() {
        repository.write("doc/adr/template.md", ADR_TEMPLATE)
        repository.write("doc/adr/001-one.md", ADR)
        val table = "[rules.architecture-decision-record]\n"

        val defaults = check()
        val tooFew = check(toml = "${table}min-options = 2\n")
        val tooMany = check(toml = "${table}max-options = 0\n")

        assertThat(defaults.issues).isEmpty()
        assertThat(listOf(tooFew, tooMany).map { rows(it) })
            .containsOnly(listOf("doc/adr/001-one.md wrong-number-of-options"))
        assertThat(valuesIn(tooFew.issues.single().message, "0", "1", "2")).containsExactly("1", "2")
        assertThat(valuesIn(tooMany.issues.single().message, "0", "1", "2")).containsExactly("1", "0", "0")
    }

    @Test
    fun `the globs of exclude leave out a tracked and an untracked file, also from the files that a hook names`() {
        repository.write("CHANGELOG.md", "# Notes\n")
        repository.write("doc/adr/template.md", "# Title\n")
        repository.commit("test@example.org", "docs: add the files")
        Files.writeString(repository.root.resolve("doc/adr/001-one.md"), "One\n")
        val toml = "[markdown]\nexclude = [\"CHANGELOG.md\", \"doc/adr/0*.md\"]\n"

        val defaults = check()
        val excluded = check(toml = toml)
        val named = check(toml = toml, files = listOf("CHANGELOG.md", "doc/adr/001-one.md"))

        assertThat(rows(defaults)).containsExactly("CHANGELOG.md:1 wrong-title", "doc/adr/001-one.md wrong-title")
        assertThat(excluded.issues).isEmpty()
        assertThat(named.issues).isEmpty()
    }

    @Test
    fun `outside a Git repository, the check reads the worktree and the globs of exclude`() {
        val root = Files.createDirectories(dir.resolve("plain"))
        Files.writeString(root.resolve(".git"), "gitdir: ${dir.resolve("missing")}\n")
        Files.writeString(root.resolve("CHANGELOG.md"), "# Notes\n")

        val defaults = check(root)
        val excluded = check(root, "[markdown]\nexclude = [\"CHANGELOG.md\"]\n")

        assertThat(rows(defaults)).containsExactly("CHANGELOG.md:1 wrong-title")
        assertThat(excluded.issues).isEmpty()
    }

    @Test
    fun `a check of the whole repository with a configuration file needs a changelog while keep-a-changelog is on`() {
        repository.write("README.md", "# Readme\n")
        val source = repository.root.resolve("code-slop.toml")
        val run = { toml: String, files: List<String> ->
            MarkdownCheck()
                .check(
                    CheckRequest(
                        repository.root,
                        Config(Toml.parse(toml), source),
                        CheckTarget.Files(files.map { Path.of(it) })
                    )
                ).issues
                .map { it.path to it.kind }
        }

        assertThat(run("", emptyList())).containsExactly("CHANGELOG.md" to "missing-changelog")
        assertThat(run(CHANGELOG_OFF, emptyList())).isEmpty()
        assertThat(run("", listOf("README.md"))).isEmpty()
        repository.write("CHANGELOG.md", "# Changelog\n")
        assertThat(run("", emptyList())).isEmpty()
    }

    @Test
    fun `the table rules turns off the format of the changelog and the structure of the records`() {
        repository.write("CHANGELOG.md", "# Notes\n\n- a change\n")
        repository.write("doc/adr/template.md", "# Title\n")
        repository.write("doc/adr/001-one.md", "One\n")
        val adrOff = "[rules.architecture-decision-record]\nenabled = false\nreason = \"the records are elsewhere\"\n"

        assertThat(check().issues.map { it.path }).contains("CHANGELOG.md", "doc/adr/001-one.md")
        assertThat(check(toml = CHANGELOG_OFF).issues.map { it.path }).containsOnly("doc/adr/001-one.md")
        assertThat(check(toml = adrOff).issues.map { it.path }).containsOnly("CHANGELOG.md")
    }

    @Test
    fun `last-unchecked-release leaves an intro and long sections of a published release alone`() {
        repository.write(
            "CHANGELOG.md",
            "# Changelog\n\n## [1.1.0] - 2026-02-01\n\n### Added\n\n- a\n\n## [1.0.0] - 2026-01-01\n\nAn intro.\n"
        )

        val checked = check()
        val unchecked = check(toml = "[rules.keep-a-changelog]\nlast-unchecked-release = \"1.0.0\"\n")

        assertThat(rows(checked)).containsExactly("CHANGELOG.md:11 line-outside-bullet")
        assertThat(unchecked.issues).isEmpty()
    }

    private companion object {
        const val CHANGELOG_OFF =
            "[rules.keep-a-changelog]\nenabled = false\nreason = \"the notes are on the releases page\"\n"
        const val ADR_TEMPLATE =
            "# Title\n\n## Decision Metadata\n\n### Status\n\nProposed/Accepted\n\n### Date\n\n### Involved\n\n" +
                "## Considered Options\n"
        const val ADR =
            "# One\n\n## Decision Metadata\n\n### Status\n\nAccepted\n\n### Date\n\n2026-11-26\n\n### Involved\n\n" +
                "- A Person\n\n## Considered Options\n\n- Option 1\n"
    }
}

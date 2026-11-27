package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

// code-slop: allow-file I1 the messages are the contract with the old checks, which the parity runs compare
class MarkdownCheckTest {
    @TempDir
    private lateinit var dir: Path

    private fun repository(limits: String): GitRepository =
        GitRepository
            .init(
                dir.resolve("repo")
            ).also { it.write("config/markdown/limits.yml", limits.trimIndent() + "\n") }

    private fun check(
        repository: GitRepository,
        toml: String = "[markdown]\n",
        files: List<String> = emptyList(),
        fix: Boolean = false
    ): CheckResult =
        MarkdownCheck().check(
            CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(files.map { Path.of(it) }), fix)
        )

    @Test
    fun `an unlisted file and a long line outside a code block and a table fail, and an ignored file is left out`() {
        val repository =
            repository(
                """
                lineLength: 20
                files:
                  - path: listed.md
                    maxLines: 9
                    source: "test"
                """
            )
        repository.write(
            "listed.md",
            "short\n```\na code line that is long\n```\n| a table row that is long |\na line that is too long\n"
        )
        repository.write("unlisted.md", "a\n")
        repository.write(".gitignore", "report.md\n")
        Files.writeString(repository.root.resolve("report.md"), "an ignored report\n")

        val result = check(repository)

        assertThat(result.violations.map { it.toString() }).containsExactly(
            "listed.md:6: the line has 23 characters, more than 20. Wrap it.",
            "unlisted.md: no entry of config/markdown/limits.yml lists this file. Add the text to a listed file."
        )
    }

    @Test
    fun `an edit of the ADR template reports the ADRs that it breaks`() {
        val repository =
            repository(
                """
                lineLength: 120
                files:
                  - path: doc/adr/template.md
                    source: "test"
                  - glob: "doc/adr/[0-9][0-9][0-9]-*.md"
                    adr:
                      template: doc/adr/template.md
                      minOptions: 0
                    source: "test"
                """
            )
        repository.write(
            "doc/adr/template.md",
            "# Title\n\n## Decision Metadata\n\n### Status\n\nProposed/Accepted\n\n## Context\n\n## Risks\n"
        )
        repository.write("doc/adr/001-a-decision.md", "# A decision\n\n## Context\n\nThe context.\n")

        val result = check(repository, files = listOf("doc/adr/template.md"))

        assertThat(result.violations.map { it.path }).contains("doc/adr/001-a-decision.md")
    }

    @Test
    fun `the tree of files also reads an ignored file, as the old check of coffee-kitty did`() {
        val repository =
            repository(
                """
                lineLength: 20
                files:
                  - path: listed.md
                    source: "test"
                """
            )
        repository.write("listed.md", "short\n")
        repository.write(".gitignore", "report.md\n")
        Files.writeString(repository.root.resolve("report.md"), "an ignored report\n")

        val result = check(repository, "[markdown]\nfiles = \"tree\"\n")

        assertThat(result.violations.map { it.path }).containsExactly("report.md")
    }

    @Test
    fun `the file of an entry with includeUnscopedRules counts the rule files without paths`() {
        val repository =
            repository(
                """
                lineLength: 120
                files:
                  - path: CLAUDE.md
                    maxLines: 4
                    includeUnscopedRules: true
                    source: "test"
                  - glob: ".claude/rules/*.md"
                    source: "test"
                """
            )
        repository.write("CLAUDE.md", "# Rules\n")
        repository.write(".claude/rules/always.md", "---\ndescription: \"always\"\n---\n\n# Always\n")
        repository.write(".claude/rules/scoped.md", "---\ndescription: \"scoped\"\npaths:\n  - \"src/**\"\n---\n")

        val result = check(repository, files = listOf(".claude/rules/always.md"))

        assertThat(result.violations.map { it.toString() }).containsExactly(
            "CLAUDE.md: 6 lines with .claude/rules/always.md, more than 4 (test). " +
                MarkdownLimits.DEFAULT_MAX_LINES_ADVICE
        )
    }

    private val ruleLimits =
        """
        lineLength: 90
        files:
          - glob: "*.md"
            source: "test"
          - glob: ".claude/rules/*.md"
            source: "test"
        """

    private fun ruleRepository(): GitRepository {
        val repository = repository(ruleLimits)
        val marker = "intro\n${RuleIndex.BEGIN}\nold\n${RuleIndex.END}\n"
        repository.write("CLAUDE.md", marker)
        repository.write("AGENTS.md", marker)
        repository.write(
            ".claude/rules/tests.md",
            "---\ndescription: \"$DESCRIPTION\"\npaths:\n  - \"src/test/**\"\n---\n"
        )
        return repository
    }

    @Test
    fun `a stale list fails, and the fix writes a wrapped list and a compact table`() {
        val repository = ruleRepository()

        val stale = check(repository, "[markdown.rule-index]\n")
        val fixed = check(repository, "[markdown.rule-index]\n", fix = true)

        assertThat(stale.violations.map { it.toString() }).containsExactly(
            "CLAUDE.md: the list of the rule files differs from the front matter of .claude/rules/*.md. Run gradle " +
                "ruleIndex instead of editing the list.",
            "AGENTS.md: the list of the rule files differs from the front matter of .claude/rules/*.md. Run gradle " +
                "ruleIndex instead of editing the list."
        )
        assertThat(fixed.violations).isEmpty()
        assertThat(Files.readString(repository.root.resolve("CLAUDE.md"))).isEqualTo(
            "intro\n${RuleIndex.BEGIN}\n" +
                "- `tests.md`: the tests of every module, their names, their levels, and the fixtures that\n" +
                "  the tests of each level share.\n${RuleIndex.END}\n"
        )
        assertThat(Files.readString(repository.root.resolve("AGENTS.md"))).contains(
            "| Rule file | Read it before you change | Content |\n|---|---|---|\n" +
                "| `.claude/rules/tests.md` | `src/test/**` | $DESCRIPTION |\n"
        )
    }

    @Test
    fun `with in-limits false only the part rule-index reports the stale lists, in one message of the repository`() {
        val repository = ruleRepository()
        val toml =
            "[markdown.rule-index]\nin-limits = false\nstale-message = \"The lists in {targets} are stale.\"\n"

        val limits = check(repository, toml)
        val lists =
            MarkdownCheck().check(
                CheckRequest(
                    repository.root,
                    Config(Toml.parse(toml)),
                    CheckTarget.Files(emptyList()),
                    only = "rule-index"
                )
            )

        assertThat(limits.violations).isEmpty()
        assertThat(
            lists.violations.map { it.toString() }
        ).containsExactly("The lists in CLAUDE.md, AGENTS.md are stale.")
    }

    @Test
    fun `the fix writes no target outside the repository and no target that Git ignores`() {
        val repository = ruleRepository()
        val outside = Files.createDirectories(dir.resolve("outside"))
        val marker = "intro\n${RuleIndex.BEGIN}\nold\n${RuleIndex.END}\n"
        val notes = Files.writeString(outside.resolve("NOTES.md"), marker)
        val shared = Files.writeString(outside.resolve("SHARED.md"), marker)
        Files.delete(repository.root.resolve("CLAUDE.md"))
        Files.createSymbolicLink(repository.root.resolve("CLAUDE.md"), shared)
        repository.write(".gitignore", "AGENTS.md\n")
        repository.git("rm", "-q", "--cached", "AGENTS.md")

        val outsideTarget =
            check(repository, "[markdown.rule-index]\ntargets = [\"../outside/NOTES.md\"]\n", fix = true)
        val linkedTarget = check(repository, "[markdown.rule-index]\ntargets = [\"CLAUDE.md\"]\n", fix = true)
        val ignoredTarget = check(repository, "[markdown.rule-index]\ntargets = [\"AGENTS.md\"]\n", fix = true)

        assertThat(listOf(outsideTarget, linkedTarget).map { it.exitCode }).containsOnly(CheckResult.EXIT_FAILURE)
        assertThat(ignoredTarget.violations.map { it.path }).containsExactly("AGENTS.md")
        assertThat(listOf(notes, shared, repository.root.resolve("AGENTS.md"))).allMatch {
            Files.readString(it) == marker
        }
    }

    @Test
    fun `the fix writes a target that links to a file in the repository, and the link stays`() {
        val repository = ruleRepository()
        Files.delete(repository.root.resolve("CLAUDE.md"))
        Files.createSymbolicLink(repository.root.resolve("CLAUDE.md"), repository.root.resolve("AGENTS.md"))

        val fixed = check(repository, "[markdown.rule-index]\ntargets = [\"CLAUDE.md\"]\n", fix = true)

        assertThat(fixed.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(Files.isSymbolicLink(repository.root.resolve("CLAUDE.md"))).isTrue()
        assertThat(Files.readString(repository.root.resolve("AGENTS.md"))).contains("`tests.md`")
    }

    @Test
    fun `an aligned table pads the columns, and blank lines surround the list`() {
        val repository = ruleRepository()

        check(repository, "[markdown.rule-index]\ntable-style = \"aligned\"\nblank-lines = true\n", fix = true)

        val width = DESCRIPTION.length
        assertThat(Files.readString(repository.root.resolve("AGENTS.md"))).isEqualTo(
            "intro\n${RuleIndex.BEGIN}\n\n" +
                "| Rule file                | Read it before you change | ${"Content".padEnd(width)} |\n" +
                "| ------------------------ | ------------------------- | ${"-".repeat(width)} |\n" +
                "| `.claude/rules/tests.md` | `src/test/**`             | $DESCRIPTION |\n" +
                "\n${RuleIndex.END}\n"
        )
    }

    @Test
    fun `a missing limits file is a failure only when the configuration names it`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("README.md", "# Readme\n")

        val unnamed = check(repository)
        val named = check(repository, "[markdown]\nlimits = \"docs/limits.yml\"\n")

        assertThat(unnamed.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(named.failures).containsExactly("The limits file docs/limits.yml does not exist.")
    }

    @Test
    fun `a rule file without front matter is a failure of the check`() {
        val repository = ruleRepository()
        repository.write(".claude/rules/plain.md", "# Plain\n")

        val result = check(repository, "[markdown.rule-index]\n")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures).containsExactly(".claude/rules/plain.md has no front matter.")
    }

    private companion object {
        const val DESCRIPTION =
            "the tests of every module, their names, their levels, and the fixtures that the tests of each level share."
    }
}

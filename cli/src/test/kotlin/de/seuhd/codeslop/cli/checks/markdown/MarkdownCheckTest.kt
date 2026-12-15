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
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

// code-slop: allow-file repeats-production-text the messages must match those of the old checks, which the parity
// runs compare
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
    fun `a file named by an absolute path through a symbolic link reports its violations`() {
        val repository = repository("lineLength: 20\nfiles:\n  - path: listed.md\n    source: \"test\"\n")
        repository.write("listed.md", "a line that is too long\n")
        val alias = Files.createSymbolicLink(dir.resolve("alias"), repository.root.toRealPath())

        val result = check(repository, files = listOf(alias.resolve("listed.md").toString()))

        assertThat(result.violations.map { "${it.path}:${it.line}" }).containsExactly("listed.md:1")
    }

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
    fun `a line of prose or of a table with an avoided word fails, outside code and the exemption comments`() {
        val repository =
            repository(
                """
                lineLength: 120
                files:
                  - path: a.md
                    source: "test"
                  - path: old.md
                    source: "test"
                """
            )
        repository.write(
            "a.md",
            "# A gate\n\n| the drift |\n```\na gate\n```\nthe `gate` task\n\n" +
                "<!-- code-slop: allow no-avoided-words-in-markdown the paragraph quotes a record -->\na gate\n" +
                "and a drift\n\n" +
                "the gate <!-- code-slop: allow no-avoided-words-in-markdown the line quotes a tool -->\n" +
                "<!-- code-slop: allow no-avoided-words-in-markdown -->\n" +
                "`<!-- code-slop: allow no-avoided-words-in-markdown -->` is the form\n"
        )
        repository.write(
            "old.md",
            "<!-- code-slop: allow-file no-avoided-words-in-markdown a record of its date -->\na gate\n"
        )
        val toml = "[markdown]\n\n[vocabulary.avoid]\ngate = \"check\"\ndrift = \"change\"\n"

        val result = check(repository, toml)

        assertThat(result.violations.map { "${it.path}:${it.line}" })
            .containsExactlyInAnyOrder("a.md:1", "a.md:3", "a.md:14")
    }

    @Test
    fun `a copy that vendor manages keeps its avoided words and its exemption comments`() {
        val repository =
            repository(
                """
                lineLength: 120
                files:
                  - glob: ".claude/code-slop/catalog/**/*.md"
                    source: "test"
                  - path: a.md
                    source: "test"
                """
            )
        val copy =
            "<!-- code-slop: allow-file no-avoided-words-in-markdown the rules quote the words that they " +
                "replace -->\n\na gate\n"
        repository.write(".claude/code-slop/catalog/rules/ai-slop/general.md", copy)
        repository.write("a.md", copy)
        val toml = "[markdown]\n\n[exemptions]\nafter = ['ADR-\\d{3} ']\n\n[vocabulary.avoid]\ngate = \"check\"\n"

        val result = check(repository, toml)

        assertThat(result.violations.map { "${it.path}:${it.line}" }).containsExactlyInAnyOrder("a.md:1", "a.md:3")
    }

    @Test
    fun `without avoided words, an exemption comment of a Markdown file is not checked`() {
        val repository = repository("lineLength: 120\nfiles:\n  - path: a.md\n    source: \"test\"\n")
        repository.write("a.md", "<!-- code-slop: allow no-avoided-words-in-markdown -->\na line\n")

        assertThat(check(repository).violations).isEmpty()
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

    @ParameterizedTest
    @ValueSource(strings = ["files = \"tree\"", "tree-exclude = [\"generated/**\"]"])
    fun `a removed key is a failure of the check that names the key and its replacement exclude`(line: String) {
        val repository = repository("lineLength: 20\nfiles:\n  - path: listed.md\n    source: \"test\"\n")
        repository.write("listed.md", "short\n")
        val key = line.substringBefore(" =")

        val result = check(repository, "[markdown]\n$line\n")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures).singleElement().asString().contains("setting $key.", "[markdown] exclude")
    }

    @ParameterizedTest
    @ValueSource(strings = ["\"generated/**\"", "[\"generated/**\", 1]", "{ path = \"generated/**\" }"])
    fun `an exclude that is no array of globs is a failure of the check`(value: String) {
        val repository = repository("lineLength: 20\nfiles:\n  - path: listed.md\n    source: \"test\"\n")
        repository.write("listed.md", "short\n")

        val result = check(repository, "[markdown]\nexclude = $value\n")

        assertThat(result.failures).singleElement().asString().startsWith("[markdown] exclude")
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
        lineLength: 100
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
            "CLAUDE.md: the list of the rule files differs from the front matter of .claude/rules/*.md. Run " +
                "code-slop check-markdown --fix instead of editing the list.",
            "AGENTS.md: the list of the rule files differs from the front matter of .claude/rules/*.md. Run " +
                "code-slop check-markdown --fix instead of editing the list."
        )
        assertThat(fixed.violations).isEmpty()
        assertThat(Files.readString(repository.root.resolve("CLAUDE.md"))).isEqualTo(
            "intro\n${RuleIndex.BEGIN}\n" +
                "- `tests.md`: the tests of every module, their names, their levels, and the fixtures that the " +
                "tests\n  of each level share.\n${RuleIndex.END}\n"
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
    fun `the fix does not write a target outside the repository or a target that Git ignores`() {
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
    fun `without a limits file, the check applies the avoided words and the writing rules to the requested files`() {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("docs/b.md", "# Notes\n\nThe tool works \u2014 and it seamlessly flushes the gate.\n")
        repository.write("docs/c.md", "# Notes\n\nThe gate.\n")
        val toml = "[vocabulary.avoid]\ngate = \"the check\"\n[writing]\nkinds = [\"doc\"]\n"

        val all = check(repository, toml)
        val one = check(repository, toml, listOf("docs/b.md"))
        val index =
            MarkdownCheck().check(
                CheckRequest(
                    repository.root,
                    Config(Toml.parse(toml)),
                    CheckTarget.Files(emptyList()),
                    only = "rule-index"
                )
            )
        val other =
            MarkdownCheck().check(
                CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()), only = "x")
            )

        assertThat(all.violations.map { "${it.path}:${it.line}" })
            .containsExactlyInAnyOrder("docs/b.md:3", "docs/b.md:3", "docs/b.md:3", "docs/c.md:3")
        assertThat(one.violations.map { it.path }.distinct()).containsExactly("docs/b.md")
        assertThat(index.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(other.failures).hasSize(1)
    }

    @ParameterizedTest
    @MethodSource("brokenRules")
    fun `a rule file without front matter, a description, or paths is a failure of the check`(
        text: String,
        failure: String
    ) {
        val repository = ruleRepository()
        repository.write(".claude/rules/plain.md", text)

        val result = check(repository, "[markdown.rule-index]\n")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures).containsExactly(".claude/rules/plain.md $failure")
    }

    @Test
    fun `with files, only their violations count, and a range of commits checks every file`() {
        val repository = repository("lineLength: 20\nfiles:\n  - path: listed.md\n    source: \"test\"")
        repository.write("listed.md", "a line that is too long\n")
        repository.write("unlisted.md", "a\n")
        val request = CheckRequest(repository.root, Config(Toml.parse("[markdown]\n")), CheckTarget.Commits("HEAD"))

        val relative = check(repository, files = listOf("./listed.md"))
        val absolute = check(repository, files = listOf(repository.root.resolve("unlisted.md").toString()))
        val commits = MarkdownCheck().check(request)

        assertThat(relative.violations.map { it.path }).containsExactly("listed.md")
        assertThat(absolute.violations.map { it.path }).containsExactly("unlisted.md")
        assertThat(commits.violations.map { it.path }).containsExactly("listed.md", "unlisted.md")
    }

    @Test
    fun `a file in a folder keeps the violation of the folder, such as the numbers of its ADRs`() {
        val repository =
            repository(
                """
                lineLength: 120
                files:
                  - path: doc/adr/template.md
                    source: "test"
                  - glob: "doc/adr/*.md"
                    adr:
                      template: doc/adr/template.md
                      minOptions: 1
                    source: "test"
                """
            )
        repository.write("doc/adr/template.md", "# Title\n\n## Decision Metadata\n\n### Status\n\nAccepted\n")
        repository.write("doc/adr/001-one.md", "# One\n")
        repository.write("doc/adr/003-three.md", "# Three\n")

        val result = check(repository, files = listOf("doc/adr/003-three.md"))

        assertThat(result.violations.map { it.path }.distinct()).containsExactly("doc/adr/003-three.md", "doc/adr")
    }

    @Test
    fun `a changed rule file keeps the stale lists and drops the violations of unrelated files`() {
        val repository = ruleRepository()
        repository.write("docs/unlisted.md", "a\n")

        val result = check(repository, "[markdown.rule-index]\n", files = listOf(".claude/rules/tests.md"))

        assertThat(result.violations.map { it.path }).containsExactly("CLAUDE.md", "AGENTS.md")
    }

    @Test
    fun `the table rule-index names the folder, the targets, the tables, and the command`() {
        val repository = repository(ruleLimits.replace(".claude/rules/", "agent-rules/"))
        val begin = RuleIndex.begin("make rules", "agent-rules/")
        repository.write("README.md", "$begin\nold\n${RuleIndex.END}\n")
        repository.write("agent-rules/a.md", "---\ndescription: \"the rule a\"\npaths:\n  - \"src/**\"\n---\n")
        repository.write("agent-rules/notes.txt", "no rule\n")
        val toml =
            "[markdown.rule-index]\nfolder = \"agent-rules\"\ntargets = [\"README.md\", \"MISSING.md\"]\n" +
                "tables = []\ncommand = \"make rules\"\n"

        val stale = check(repository, toml, files = listOf("agent-rules/a.md"))
        check(repository, toml, fix = true)

        assertThat(stale.violations.map { it.toString() }).containsExactly(
            "README.md: the list of the rule files differs from the front matter of agent-rules/*.md. Run make " +
                "rules instead of editing the list."
        )
        assertThat(Files.readString(repository.root.resolve("README.md")))
            .isEqualTo("$begin\n- `a.md`: the rule a\n${RuleIndex.END}\n")
    }

    @Test
    fun `without the folder of the rule files, a list of no rules is current`() {
        val repository = repository(ruleLimits)
        repository.write("CLAUDE.md", "${RuleIndex.BEGIN}\n\n${RuleIndex.END}\n")

        val result = check(repository, "[markdown.rule-index]\ntargets = [\"CLAUDE.md\"]\n")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
    }

    @Test
    fun `a limits entry without a source is a failure of the check`() {
        val repository = repository("lineLength: 120\nfiles:\n  - path: README.md\n")

        val result = check(repository)

        assertThat(result.failures).containsExactly("An entry of config/markdown/limits.yml has no source.")
    }

    @Test
    fun `the keys of coffee-kitty change the end of a bullet, the bullets of an ADR, and the message of a status`() {
        val repository =
            repository(
                """
                lineLength: 120
                files:
                  - path: CHANGELOG.md
                    changelog: true
                    source: "test"
                  - path: doc/adr/template.md
                    source: "test"
                  - glob: "doc/adr/*.md"
                    adr:
                      template: doc/adr/template.md
                      minOptions: 1
                    source: "test"
                """
            )
        repository.write("CHANGELOG.md", "# Changelog\n\n## [Unreleased]\n\n### Added\n\n- one\n\n  two\n")
        repository.write("doc/adr/template.md", ADR_TEMPLATE)
        repository.write("doc/adr/001-one.md", ADR.replace("Accepted", "Approved"))
        val toml =
            "[markdown]\nchangelog-blank-line-ends-bullet = true\nadr-bullets = [\"* \"]\n" +
                "adr-status-message = \"Pick a status of the template.\"\n"

        val defaults = check(repository)
        val compatible = check(repository, toml)

        assertThat(defaults.violations.map { it.toString() }.single())
            .startsWith("doc/adr/001-one.md: the status is one of Proposed/Accepted")
        assertThat(compatible.violations.map { it.toString() }).containsExactly(
            "CHANGELOG.md:9: a section holds only bullets ('- ') and their continuation lines (two spaces).",
            "doc/adr/001-one.md: Pick a status of the template.",
            "doc/adr/001-one.md: Involved lists a person.",
            "doc/adr/001-one.md: the ADR has 0 considered options, not at least 1 (test)."
        )
    }

    @Test
    fun `the globs of exclude leave out a tracked and an untracked file, also from the files that a hook names`() {
        val repository = repository("lineLength: 120\nfiles:\n  - path: listed.md\n    source: \"test\"")
        repository.write("listed.md", "a\n")
        repository.write("generated/api.md", "a\n")
        repository.write("prompt.md", "a\n")
        repository.commit("test@example.org", "docs: add the files")
        Files.writeString(repository.root.resolve("notes.md"), "an untracked note\n")
        val toml = "[markdown]\nexclude = [\"generated/**\", \"notes.md\"]\n"

        val defaults = check(repository)
        val excluded = check(repository, toml)
        val named = check(repository, toml, listOf("generated/api.md", "prompt.md"))

        assertThat(defaults.violations.map { it.path }).containsExactly("generated/api.md", "notes.md", "prompt.md")
        assertThat(excluded.violations.map { it.path }).containsExactly("prompt.md")
        assertThat(named.violations.map { it.path }).containsExactly("prompt.md")
    }

    @Test
    fun `outside a Git repository, the check reads the worktree without build output and the globs of exclude`() {
        val root = Files.createDirectories(dir.resolve("plain"))
        Files.writeString(root.resolve(".git"), "gitdir: ${dir.resolve("missing")}\n")
        val files =
            mapOf(
                "config/markdown/limits.yml" to "lineLength: 9\nfiles:\n  - path: listed.md\n    source: t\n",
                "listed.md" to "a\n",
                "unlisted.md" to "a\n",
                "build/out.md" to "a\n",
                "a/node_modules/b.md" to "a\n",
                "generated/api.md" to "a\n"
            )
        files.forEach { (path, text) ->
            val file = root.resolve(path)
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
        }

        fun request(toml: String) = CheckRequest(root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))

        val defaults = MarkdownCheck().check(request("[markdown]\n"))
        val excluded = MarkdownCheck().check(request("[markdown]\nexclude = [\"generated/**\"]\n"))

        assertThat(defaults.violations.map { it.path }).containsExactly("generated/api.md", "unlisted.md")
        assertThat(excluded.violations.map { it.path }).containsExactly("unlisted.md")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "",
            "lineLength: 120",
            "lineLength: 120\nfiles:\n  - glob: \"**\"\n    maxLines: \"200\"\n    source: test",
            "lineLength: 120\nfiles: ["
        ]
    )
    fun `a malformed limits file is a failure of the check that names the file`(limits: String) {
        val result = check(repository(limits))

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_FAILURE)
        assertThat(result.failures).singleElement().asString().startsWith("config/markdown/limits.yml")
    }

    companion object {
        @JvmStatic
        fun brokenRules(): List<Arguments> =
            listOf(
                Arguments.of("# Plain\n", "has no front matter."),
                Arguments.of("---\n---\n", "has no description."),
                Arguments.of("---\ndescription: \"plain\"\n---\n", "has no paths.")
            )

        private const val ADR_TEMPLATE =
            "# Title\n\n## Decision Metadata\n\n### Status\n\nProposed/Accepted\n\n### Date\n\n### Involved\n\n" +
                "## Considered Options\n"
        private const val ADR =
            "# One\n\n## Decision Metadata\n\n### Status\n\nAccepted\n\n### Date\n\n2026-11-26\n\n### Involved\n\n" +
                "- A Person\n\n## Considered Options\n\n- Option 1\n"
        private const val DESCRIPTION =
            "the tests of every module, their names, their levels, and the fixtures that the tests of each level share."
    }
}

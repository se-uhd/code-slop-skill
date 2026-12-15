package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.catalog.CatalogCheck
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.SessionText
import de.seuhd.codeslop.cli.hook.Text
import de.seuhd.codeslop.cli.lang.Languages
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/** The kind `instruction` in the checks, the catalog check, the report, and the hooks that check briefs. */
class InstructionChecksTest {
    @TempDir
    private lateinit var dir: Path

    private fun config(toml: String) = Config(Toml.parse(toml))

    private fun rules(violations: List<Violation>): List<String> =
        violations.map { "${it.path}:${it.line ?: 0} ${RULE.find(it.message)?.groupValues?.get(1) ?: "-"}" }

    private fun repository(): GitRepository {
        val repository = GitRepository.init(dir.resolve("repo"))
        repository.write("AGENTS.md", "# Agents\n\n$SENTENCE\n")
        repository.write("plugins/a/skills/review/SKILL.md", "# Review\n\n$LONG\n")
        repository.write("README.md", "# Readme\n\n$SENTENCE $LONG\n")
        repository.write(".claude/rules/tests.md", "Keep the option that the record chose.\n")
        return repository
    }

    @Test
    fun `check-markdown applies the rules of instruction to the instructions and those of doc to every file`() {
        val repository = repository()
        val toml = "[writing]\nkinds = ['instruction']\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))
        val docs = CheckRequest(repository.root, config(toml.replace("instruction", "doc")), request.target)

        assertThat(rules(MarkdownCheck().check(request).violations)).containsExactlyInAnyOrder(
            ".claude/rules/tests.md:1 no-personification",
            "AGENTS.md:3 no-personification",
            "plugins/a/skills/review/SKILL.md:3 sentence-within-word-limit"
        )
        assertThat(rules(MarkdownCheck().check(docs).violations)).containsExactlyInAnyOrder(
            ".claude/rules/tests.md:1 no-personification",
            "AGENTS.md:3 no-personification",
            "README.md:3 no-personification"
        )
    }

    @Test
    fun `an exemption comment and an exclusion keep an instruction as it is`() {
        val repository = repository()
        repository.write(
            "AGENTS.md",
            "# Agents\n\n<!-- code-slop: allow no-personification the line quotes a wrong sentence -->\n" +
                "$SENTENCE\n"
        )
        val toml =
            "[writing]\nkinds = ['instruction']\n" +
                "exclude = [{ path = 'plugins/**', reason = 'a copy of the skills' }]\n"
        val request = CheckRequest(repository.root, config(toml), CheckTarget.Files(emptyList()))

        assertThat(
            rules(MarkdownCheck().check(request).violations)
        ).containsExactly(".claude/rules/tests.md:1 no-personification")
    }

    @Test
    fun `the catalog check applies the rules of instruction to the prose fields of the catalogs`() {
        val repository = GitRepository.init(dir.resolve("checkout"))
        repository.write(
            "plugins/code-slop/rules/review.toml",
            "[[rule]]\nid = \"R1\"\ntitle = \"A rule\"\ndetection = \"judgment\"\n" +
                "principle = \"\"\"\nReport the limit that \\\nthe setting decides for each file.\\\n\"\"\"\n"
        )
        repository.write("plugins/code-slop/rules/notes.md", "$SENTENCE\n")
        repository.write("cli/src/test/resources/rules/tests.toml", "[[rule]]\nfix = \"The record chose.\"\n")
        val on = config("[writing]\nkinds = ['instruction']\n")

        fun check(config: Config) =
            CatalogCheck(
                Resources.repository(repository.root),
                emptyList(),
                emptyList(),
                Languages.all,
                instructions = CatalogInstructions(config, repository.root)
            ).check(emptyMap()).violations.filter { it.line != null }

        assertThat(rules(check(on))).containsExactly("plugins/code-slop/rules/review.toml:6 no-personification")
        assertThat(check(Config.EMPTY)).isEmpty()
        val excluded = "exclude = [{ path = '**/review.toml', reason = 'a copy' }]\n"
        assertThat(check(config("[writing]\nkinds = ['instruction']\n$excluded"))).isEmpty()
        Files.delete(repository.root.resolve("plugins/code-slop/rules/review.toml"))
        assertThat(CatalogInstructions(on, repository.root).violations()).isEmpty()
        assertThat(CatalogInstructions(on, Files.createDirectories(dir.resolve("plain"))).violations()).isEmpty()
    }

    @Test
    fun `the writing report reads the instructions of a repository, and a catalog as instructions`() {
        val repository = repository()
        repository.write(
            "rules/tests.toml",
            "[[rule]]\nid = \"asserts-only-own-setup\"\nfix = \"Keep the option that the record chose.\"\n" +
                "examples = []\n"
        )
        val out = ByteArrayOutputStream()
        val err = PrintStream(ByteArrayOutputStream())
        val terminal = Terminal(PrintStream(out), err, repository.root.toRealPath(), ByteArrayInputStream(ByteArray(0)))

        assertThat(Cli(terminal).run(listOf("writing", "--kinds", "instruction"))).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(lines(out)).containsExactlyInAnyOrder(
            ".claude/rules/tests.md:1 no-personification",
            "AGENTS.md:3 no-personification",
            "plugins/a/skills/review/SKILL.md:3 sentence-within-word-limit",
            "rules/tests.toml:3 no-personification"
        )
        out.reset()
        assertThat(Cli(terminal).run(listOf("writing", "--as", "instruction", "rules/tests.toml", "README.md")))
            .isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(
            lines(out)
        ).containsExactly(
            "rules/tests.toml:3 no-personification",
            "README.md:3 sentence-within-word-limit",
            "README.md:3 no-personification"
        )
        out.reset()
        assertThat(Cli(terminal).run(listOf("writing", "--kinds", "doc", "AGENTS.md"))).isEqualTo(0)
        assertThat(lines(out)).containsExactly("AGENTS.md:3 no-personification")
    }

    @Test
    fun `a brief with a thing as the actor, an undefined abbreviation, or a long sentence is refused`() {
        val findings =
            WritingTexts().check(
                dir,
                Config.EMPTY,
                SessionText.BRIEF,
                listOf(Text("brief", "Keep the option that the record chose.\n\nName the RW area.\n\n$LONG\n"))
            )

        assertThat(
            rules(findings.blocking)
        ).containsExactly(
            "brief:1 no-personification",
            "brief:3 define-abbreviations",
            "brief:5 sentence-within-word-limit"
        )
        assertThat(findings.notes).isEmpty()
        val post = listOf(Text("post", "Keep the option that the record chose.\n"))
        val posted = WritingTexts().check(dir, Config.EMPTY, SessionText.POST, post)
        assertThat(posted.blocking).isEmpty()
        assertThat(rules(posted.notes)).containsExactly("post:1 no-personification")
    }

    private fun lines(out: ByteArrayOutputStream): List<String> =
        out.toString().lines().filter { it.isNotBlank() && "[candidate]" !in it }.map { line ->
            "${line.substringBefore(": ")} ${RULE.find(line)?.groupValues?.get(1)}"
        }

    private companion object {
        const val SENTENCE = "Report the limit that the setting decides for each file."
        val RULE = Regex("""\(([a-z]+(?:-[a-z]+)+):""")
        val LONG = (1..4).joinToString("\n") { (1..10).joinToString(" ") { "word" } } + "."
    }
}

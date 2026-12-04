package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.MarkdownCheck
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText

/**
 * The review skills write their reports to `build/code-slop/`, whose `.gitignore` ignores every file in the folder, so
 * that no check of a repository reads a report. The repository of the tests is the case of seuhd-infra on 2026-12-03:
 * Git does not ignore `build/`, and the limits file of the Markdown files has no entry for a report.
 */
class SkillReportsTest {
    @TempDir
    lateinit var work: Path

    private val skills: Path = Path.of(System.getProperty("user.dir")).parent.resolve("plugins/code-slop/skills")
    private val report = "build/code-slop/review-tests-diff.md"

    private fun texts(): Map<String, String> =
        Files
            .list(skills)
            .use { dirs -> dirs.toList() }
            .map { it.resolve("SKILL.md") }
            .filter(Files::isRegularFile)
            .associate { it.parent.fileName.toString() to it.readText() }

    private fun commands(text: String): List<String> =
        BLOCK
            .findAll(text)
            .map { it.groupValues[1].trimIndent().trim() }
            .filter { FOLDER in it }
            .toList()

    private fun command(): String = texts().values.flatMap(::commands).first()

    private fun repository(): Repository =
        Repository(work.resolve("repo")).apply {
            write(".gitignore", ".DS_Store\n*.log\n")
            write(".claude/code-slop/code-slop.toml", "[markdown]\nlimits = \"config/markdown/limits.yml\"\n")
            write(
                "config/markdown/limits.yml",
                "lineLength: 120\nfiles:\n  - path: README.md\n    maxLines: 10\n    source: \"the test\"\n"
            )
            write("README.md", "# Repository\n")
            commit()
        }

    private fun run(
        root: Path,
        command: String
    ) {
        val process =
            ProcessBuilder("sh", "-c", command)
                .directory(root.toFile())
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { output }
    }

    private fun markdown(root: Path): List<Violation> =
        MarkdownCheck().check(CheckRequest(root, Config.load(root), CheckTarget.Files(emptyList()))).violations

    @Test
    fun `each skill with a report creates the folder of the reports with one command before it writes`() {
        val texts = texts()
        val reporting = texts.filterValues { FOLDER in it }.keys
        val creating = texts.filterValues { commands(it).isNotEmpty() }.keys
        val followed =
            reporting.associateWith { name -> FOLLOWS.findAll(texts.getValue(name)).map { it.groupValues[1] }.toSet() }

        assertThat(reporting).contains("review-tests-diff", "review-comments", "adversarial-review-diff")
        assertThat(reporting.filter { name -> name !in creating && followed.getValue(name).none { it in creating } })
            .isEmpty()
        assertThat(texts.values.flatMap(::commands).toSet()).hasSize(1)
    }

    @Test
    fun `check-markdown and git status leave out a report in the folder of the reports`() {
        val repository = repository()
        run(repository.root, command())
        run(repository.root, command())
        repository.write(report, "# Review of the tests of the change\n")

        assertThat(markdown(repository.root)).isEmpty()
        assertThat(repository.git("status", "--porcelain")).isEmpty()
    }

    @Test
    fun `check-markdown fails on a report in build without the command of the skills`() {
        val repository = repository()
        repository.write(report, "# Review of the tests of the change\n")

        assertThat(markdown(repository.root).map { it.path to it.line }).containsExactly(report to null)
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `the hook after the edit of a report checks nothing`(client: String) {
        val repository = repository()
        run(repository.root, command())
        repository.write(report, "# Review of the tests of the change\n")

        val output = Dispatcher(repository.root).handle(Events.edit(client, repository.root, report))

        assertThat(output).isEqualTo(HookOutput(CheckResult.EXIT_CLEAN))
    }

    @ParameterizedTest
    @ValueSource(strings = ["claude", "codex", "pi"])
    fun `the hook blocks the edit of a report in build without the command of the skills`(client: String) {
        val repository = repository()
        repository.write(report, "# Review of the tests of the change\n")

        val output = Dispatcher(repository.root).handle(Events.edit(client, repository.root, report))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("$report:")
    }

    private companion object {
        const val FOLDER = "build/code-slop/"
        const val TIMEOUT = 60L
        val BLOCK = Regex("^ *```sh\\n(.*?)^ *```$", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        val FOLLOWS = Regex("""<skill-dir>/\.\./([a-z-]+)""")
    }
}

package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

// code-slop: allow-file I1 the old checks printed these messages, which coffee-kitty keeps verbatim

/**
 * Compares the checks under the configuration of coffee-kitty with the old checks of coffee-kitty on the same input.
 * `expected-old.txt` holds what `scripts/check-commit-message.sh` and the Markdown classes of `build-logic` printed for
 * the fixtures, and each key of the configuration changes the result when it is missing.
 */
class CoffeeKittyParityTest {
    @TempDir
    private lateinit var dir: Path

    private var runs = 0

    private fun fresh(name: String): Path = dir.resolve("$name-${runs++}")

    private val fixtures = Path.of(javaClass.getResource("/parity/coffee-kitty")!!.toURI())
    private val toml = fixtures.resolve("code-slop.toml").readText()
    private val messages = fixtures.resolve("commit").listDirectoryEntries("[0-9]*.txt").sortedBy { it.name }
    private val expectedCommits = sections(fixtures.resolve("commit/expected-old.txt").readText())

    private fun config(without: String? = null): Config =
        Config(Toml.parse(toml.lines().filterNot { without != null && it.startsWith("$without =") }.joinToString("\n")))

    private fun sections(text: String): Map<String, List<String>> {
        val sections = linkedMapOf<String, MutableList<String>>()
        text.lines().filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("== ")) sections[line] = mutableListOf() else sections.values.last() += line
        }
        return sections
    }

    /** The message files while Git records a merge, which the old script checked as any other message file. */
    private fun messageFiles(config: Config): Map<String, List<String>> {
        val repository = GitRepository.init(fresh("files"))
        repository.commit("test@example.org", "docs: fix a typo\n\n- a")
        Files.writeString(repository.root.resolve(".git/MERGE_HEAD"), repository.head() + "\n")
        return messages.associate { file ->
            val result = CommitCheck().check(CheckRequest(repository.root, config, CheckTarget.MessageFile(file)))
            "== ${file.name} exit ${exit(result)}" to result.violations.map { it.toString() }
        }
    }

    private fun range(config: Config): Map<String, List<String>> {
        val repository = GitRepository.init(fresh("range"))
        messages.forEach { repository.commit("test@example.org", it.readText()) }
        val result = CommitCheck().check(CheckRequest(repository.root, config, CheckTarget.Commits("HEAD")))
        val lines = result.violations.map { "commit: ${it.message}" }.sorted()
        return mapOf("== range exit ${exit(result)}" to lines)
    }

    private fun markdown(config: Config): List<String> {
        val root = fresh("markdown")
        val source = fixtures.resolve("markdown")
        Files.walk(source).use { paths ->
            paths.filter { Files.isRegularFile(it) && it.name != "expected-old.txt" }.forEach { file ->
                val name = source.relativize(file).toString().replace("gitignore", ".gitignore")
                Files.createDirectories(root.resolve(name).parent)
                Files.copy(file, root.resolve(name))
            }
        }
        val repository = GitRepository.init(root)
        repository.git("add", "-A")
        val result = MarkdownCheck().check(CheckRequest(repository.root, config, CheckTarget.Files(emptyList())))
        return result.violations.map { it.toString() }.sorted()
    }

    private fun exit(result: CheckResult): Int = if (result.exitCode == CheckResult.EXIT_CLEAN) 0 else 1

    @Test
    fun `the commit messages fail as in the old script, also while Git records a merge and in a range`() {
        assertThat(messageFiles(config()) + range(config())).isEqualTo(expectedCommits)
    }

    @Test
    fun `each key of the commit messages restores a rule of the old script`() {
        val keys = listOf("check-merges", "scissors", "trim-trailing-whitespace")

        val files = expectedCommits.filterKeys { it != RANGE }

        val unchanged = keys.filter { messageFiles(config(without = it)) == files }

        assertThat(unchanged).isEmpty()
        assertThat(range(config(without = "comment-lines"))).isNotEqualTo(expectedCommits.filterKeys { it == RANGE })
    }

    @Test
    fun `the Markdown files fail as in the old build-logic, and each key restores one of its rules`() {
        val expected =
            fixtures
                .resolve("markdown/expected-old.txt")
                .readText()
                .lines()
                .filter { it.isNotEmpty() }
        val keys = listOf("files", "changelog-blank-line-ends-bullet", "adr-bullets", "adr-status-message")

        val unchanged = keys.filter { markdown(config(without = it)) == expected }

        assertThat(markdown(config())).isEqualTo(expected)
        assertThat(unchanged).isEmpty()
    }

    private companion object {
        const val RANGE = "== range exit 1"
    }
}

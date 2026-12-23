package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The review skills write their reports to `build/code-slop/`, which has a `.gitignore` that ignores every file in the
 * folder, so that no check in a repository reads a report. The test repository reproduces seuhd-infra on 2026-12-03:
 * Git does not ignore `build/`, so Git would list a report without the `.gitignore` of the folder.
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
            write("config/code-slop.toml", "[markdown]\n")
            write("README.md", "# Repository\n")
            write("CHANGELOG.md", "# Changelog\n")
            commit()
        }

    private fun run(
        root: Path,
        command: String
    ) {
        check(exit(root, command) == 0) { command }
    }

    private fun exit(
        root: Path,
        command: String
    ): Int =
        ProcessBuilder("sh", "-c", command)
            .directory(root.toFile())
            .redirectErrorStream(true)
            .finish(TIMEOUT)
            .code

    @Test
    fun `each skill with a report creates the folder of the reports with one command before it writes`() {
        val texts = texts()
        val reporting = texts.filterValues { FOLDER in it }.keys
        val creating = texts.filterValues { commands(it).isNotEmpty() }.keys
        val followed =
            reporting.associateWith { name -> FOLLOWS.findAll(texts.getValue(name)).map { it.groupValues[1] }.toSet() }

        assertThat(reporting)
            .contains("review-tests-diff", "review-comments", "review-comments-diff", "review-diff", "review-rework")
        assertThat(reporting.filter { name -> name !in creating && followed.getValue(name).none { it in creating } })
            .isEmpty()
        assertThat(texts.values.flatMap(::commands).toSet()).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["build", "build/code-slop", "build/code-slop/.gitignore", "build/code-slop/review-tests.md"]
    )
    fun `the command of the skills stops at a symbolic link on its way and writes nothing outside`(link: String) {
        val repository = repository()
        val outside = Files.createDirectories(work.resolve("outside"))
        val kept = Files.writeString(outside.resolve("kept.txt"), "kept\n")
        val path = repository.root.resolve(link)
        Files.createDirectories(path.parent)
        Files.createSymbolicLink(path, if (link.endsWith(".gitignore")) kept else outside)

        val exit = exit(repository.root, command())

        val files = Files.walk(outside).use { stream -> stream.filter(Files::isRegularFile).toList() }
        assertThat(exit).isNotZero()
        assertThat(files).containsExactly(kept)
        assertThat(kept.readText()).isEqualTo("kept\n")
    }

    @Test
    fun `the command of the skills fails in a folder below the root and writes nothing`() {
        val repository = repository()
        val folder = Files.createDirectories(repository.root.resolve("docs"))

        val exit = exit(folder, command())

        assertThat(exit).isNotZero()
        assertThat(folder.resolve("build")).doesNotExist()
        assertThat(repository.root.resolve("build")).doesNotExist()
    }

    @Test
    fun `the command of the skills fails in the Git directory and writes nothing`() {
        val repository = repository()
        val git = repository.root.resolve(".git")

        val exit = exit(git, command())

        assertThat(exit).isNotZero()
        assertThat(git.resolve("build")).doesNotExist()
    }

    @Test
    fun `the command of the skills fails outside a Git repository and writes nothing`() {
        val folder = Files.createDirectories(work.resolve("plain"))

        val exit = exit(folder, command())

        assertThat(exit).isNotZero()
        assertThat(folder.resolve("build")).doesNotExist()
    }

    @Test
    fun `git status leaves out a report in the folder of the reports`() {
        val repository = repository()
        run(repository.root, command())
        run(repository.root, command())
        repository.write(report, "# Review of the tests of the change\n")

        assertThat(repository.git("status", "--porcelain", "--untracked-files=all")).isEmpty()
    }

    @Test
    fun `git status lists a report in build without the command of the skills`() {
        val repository = repository()
        repository.write(report, "# Review of the tests of the change\n")

        assertThat(repository.git("status", "--porcelain", "--untracked-files=all")).contains(report)
    }

    @Test
    fun `check-files after the edit of a report checks nothing`() {
        val repository = repository()
        run(repository.root, command())
        repository.write(report, "# Review of the tests of the change\n")

        val output = FileChecks(repository.root).check(listOf(repository.root.resolve(report)), null)

        assertThat(output).isEqualTo(CheckResult())
    }

    private companion object {
        const val FOLDER = "build/code-slop/"
        const val TIMEOUT = 60L
        val BLOCK = Regex("^ *```sh\\n(.*?)^ *```$", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        val FOLLOWS = Regex("""<skill-dir>/\.\./([a-z-]+)""")
    }
}

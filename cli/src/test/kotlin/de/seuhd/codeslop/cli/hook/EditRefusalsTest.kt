package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The refusals of the push guard for an edit (ADR 015), through `check-git-directory-paths` in a repository that
 * requires review records. The guard refuses an edit by its path: a write into the code-slop folder and each edit of a
 * Git configuration file.
 */
class EditRefusalsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("code-slop.toml", "[review]\nrequired = true\n")
            commit()
            git("config", "core.hooksPath", ".githooks")
        }
    }

    // ADR-017 the exit code and stderr of check-git-directory-paths for the edit of [path] in the worktree [dir]
    private fun edit(
        path: String,
        dir: Path = repository.root
    ): Pair<Int, String> {
        val err = ByteArrayOutputStream()
        val stdin = ByteArrayInputStream(ByteArray(0))
        val terminal = Terminal(PrintStream(ByteArrayOutputStream()), PrintStream(err), dir, stdin)
        return Cli(terminal).run(listOf("check-git-directory-paths", "--", path)) to err.toString()
    }

    @Test
    fun `refuses a write into the code-slop folder and names the path, and lets a write elsewhere run`() {
        val record = ".git/code-slop/reviews/r/record.json"

        val inside = edit(record)
        val elsewhere = edit("docs/notes.md")

        assertThat(inside.first).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(inside.second)
            .startsWith("[code-slop-folder-change] ")
            .contains("`${repository.root.resolve(record)}`")
        assertThat(elsewhere).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `refuses a write through a symbolic link to the code-slop folder and through an absolute path`() {
        Files.createDirectories(repository.root.resolve(".git/code-slop"))
        Files.createSymbolicLink(repository.root.resolve("records"), repository.root.resolve(".git/code-slop"))
        val guard = ShellGuard(repository.root, repository.root.resolve(".git"), { ".githooks" })

        val paths = listOf("records/x.json", "${repository.root}/.git/code-slop/x", "records.txt")

        assertThat(paths.map { path -> guard.edit(repository.root.resolve(path)).map { it.kind } }).containsExactly(
            listOf(Refusal.Kind.FOLDER),
            listOf(Refusal.Kind.FOLDER),
            emptyList()
        )
    }

    @Test
    fun `refuses each edit of a Git configuration file by its path, and lets an edit of another Git file run`() {
        repository.git("worktree", "add", "-q", work.resolve("linked").toString())
        val files = listOf(".git/config", ".git/config.worktree", ".git/worktrees/linked/config.worktree")

        val refused = files.map(::edit)
        val other = edit(".git/worktrees/linked/HEAD")

        assertThat(files.zip(refused)).allSatisfy { (file, result) ->
            assertThat(result.first).isEqualTo(CheckResult.EXIT_ISSUES)
            assertThat(result.second.trim().lines())
                .singleElement()
                .asString()
                .startsWith("[hooks-path-change] ")
                .contains("`${repository.root.resolve(file)}`")
        }
        assertThat(other).isEqualTo(CheckResult.EXIT_CLEAN to "")
    }

    @Test
    fun `lets every edit run in a repository that does not require review records`() {
        val plain = Repository(work.resolve("plain"))
        plain.write("README.md", "x\n")
        plain.commit()

        val results = listOf(".git/code-slop/x", ".git/config").map { edit(it, plain.root) }

        assertThat(results).containsOnly(CheckResult.EXIT_CLEAN to "")
    }
}

package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.Ended
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Git hooks `commit-msg` and `post-commit` of this repository, with a stub of `mise` that prints its arguments and,
 * for a call with `-C`, the first line of its input, and exits with a given code, a stub of the wrapper script, and the
 * copy of the commit format check of ai-slop. A line that another tool appends to `commit-msg` runs after the passed
 * checks.
 */
class CommitHooksTest {
    @TempDir
    lateinit var work: Path

    private val checkout: Path = Path.of(System.getProperty("user.dir")).parent

    private fun run(
        hook: String,
        exitCode: Int,
        appended: String = "",
        message: String = MESSAGE
    ): Ended {
        val repository = Repository(Files.createTempDirectory(work, "$hook-$exitCode-"))
        val text = Files.readString(checkout.resolve(".githooks/$hook"))
        val script = repository.write(".githooks/$hook", text + appended)
        repository.write("plugins/code-slop/hooks/run-code-slop.sh", "echo \"wrapper $*\"\n")
        for (file in listOf(".ai-slop/check_commit_format.py", ".ai-slop/commit-format.json")) {
            repository.write(file, Files.readString(checkout.resolve(file)))
        }
        repository.write("message", message)
        val mise = work.resolve("bin-$hook-$exitCode/mise")
        Files.createDirectories(mise.parent)
        Files.writeString(mise, "#!/bin/sh\necho \"mise $*\"\n[ \"$1\" != -C ] || head -n 1\nexit $exitCode\n")
        mise.toFile().setExecutable(true)
        return ProcessBuilder("sh", script.toString(), "message")
            .directory(repository.root.toFile())
            .redirectErrorStream(true)
            .apply {
                environment()["PATH"] = "${mise.parent}:/usr/bin:/bin"
            }.finish(TIMEOUT_SECONDS)
            .let { Ended(it.code, it.output.replace(repository.root.toRealPath().toString(), "<root>"), it.error) }
    }

    private fun commands(ended: Ended): List<List<String>> =
        ended.output
            .lines()
            .filter(String::isNotBlank)
            .map { it.split(' ') }

    @Test
    fun `commit-msg runs git-sumi, then an appended line after a passed check, and stops at a failed check`() {
        val passed = run("commit-msg", 0, APPENDED)
        val failed = run("commit-msg", 1, APPENDED)

        assertThat(passed.code).isZero()
        assertThat(commands(passed)).containsExactly(GIT_SUMI, SUBJECT, listOf("appended"))
        assertThat(failed.code).isNotZero()
        assertThat(commands(failed)).containsExactly(GIT_SUMI, SUBJECT)
    }

    @Test
    fun `commit-msg stops after a passed git-sumi when the commit format check of ai-slop fails`() {
        val withoutBullets = run("commit-msg", 0, APPENDED, "fix: a change\n")

        assertThat(withoutBullets.code).isNotZero()
        assertThat(commands(withoutBullets)).startsWith(GIT_SUMI).doesNotContain(listOf("appended"))
    }

    @Test
    fun `post-commit builds the jar before the scan of the commit, and scans nothing when the build fails`() {
        val built = run("post-commit", 0)
        val broken = run("post-commit", 1)

        val build = listOf("mise", "exec", "--", "gradle", "-q", ":cli:shadowJar")
        assertThat(commands(built)).containsExactly(build, listOf("wrapper", "scan-commit-tests", "HEAD"))
        assertThat(commands(broken)).containsExactly(build)
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val APPENDED = "echo appended\n"
        const val MESSAGE = "fix: a change\n\n- Change a line.\n"
        val SUBJECT = MESSAGE.lines().first().split(' ')
        val GIT_SUMI =
            listOf("mise", "-C", ".config/code-slop", "exec", "--", "git-sumi", "--config", "<root>/config/sumi.toml")
    }
}

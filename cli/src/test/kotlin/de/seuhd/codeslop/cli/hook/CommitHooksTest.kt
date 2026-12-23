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
 * The Git hooks `commit-msg` and `post-commit` of this repository, with a stub of `mise` that prints its arguments and
 * exits with a given code, a stub of the wrapper script, and the copy of the commit format check of ai-slop. A line
 * that another tool appends to `commit-msg` runs after the passed checks.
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
        repository.write("plugins/code-slop/hooks/run-code-slop.sh", "echo \"wrapper \$*\"\n")
        for (file in listOf(".ai-slop/check_commit_format.py", ".ai-slop/commit-format.json")) {
            repository.write(file, Files.readString(checkout.resolve(file)))
        }
        repository.write("message", message)
        val mise = work.resolve("bin-$hook-$exitCode/mise")
        Files.createDirectories(mise.parent)
        Files.writeString(mise, "#!/bin/sh\necho \"mise \$*\"\nexit $exitCode\n")
        mise.toFile().setExecutable(true)
        return ProcessBuilder("sh", script.toString(), "message")
            .directory(repository.root.toFile())
            .redirectErrorStream(true)
            .apply {
                environment()["PATH"] = "${mise.parent}:/usr/bin:/bin"
                environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
                environment()["GIT_CONFIG_NOSYSTEM"] = "1"
            }.finish(TIMEOUT_SECONDS)
    }

    @Test
    fun `commit-msg runs git-sumi, then an appended line after a passed check, and stops at a failed check`() {
        val passed = run("commit-msg", 0, APPENDED)
        val failed = run("commit-msg", 1, APPENDED)

        assertThat(passed.code).isZero()
        assertThat(passed.output.lines().filter(String::isNotBlank)).containsExactly(
            "mise exec -- git-sumi --config config/sumi.toml --file message",
            "appended"
        )
        assertThat(failed.code).isNotZero()
        assertThat(failed.output).doesNotContain("appended")
    }

    @Test
    fun `commit-msg stops after a passed git-sumi when the commit format check of ai-slop fails`() {
        val withoutBullets = run("commit-msg", 0, APPENDED, "fix: a change\n")

        assertThat(withoutBullets.code).isNotZero()
        assertThat(withoutBullets.output).startsWith("mise exec -- git-sumi").doesNotContain("appended")
    }

    @Test
    fun `post-commit builds the jar before the scan of the commit, and scans nothing when the build fails`() {
        val built = run("post-commit", 0)
        val broken = run("post-commit", 1)

        assertThat(built.output.lines().filter(String::isNotBlank)).containsExactly(
            "mise exec -- gradle -q :cli:shadowJar",
            "wrapper scan-commit-tests HEAD"
        )
        assertThat(broken.output).doesNotContain("wrapper")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 60L
        const val APPENDED = "echo appended\n"
        const val MESSAGE = "fix: a change\n\n- Change a line.\n"
    }
}

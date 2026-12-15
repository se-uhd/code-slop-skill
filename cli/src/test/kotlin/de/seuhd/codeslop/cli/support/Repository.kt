package de.seuhd.codeslop.cli.support

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * A Git repository in a temporary directory for tests that run Git. Git runs without the global and the system
 * configuration and with an identity set in the repository, so a test passes on a machine without a Git identity, such
 * as in CI.
 */
class Repository(
    dir: Path
) {
    val root: Path = Files.createDirectories(dir).toRealPath()

    init {
        git("init", "-q", "-b", "main")
        git("config", "user.name", "Test")
        git("config", "user.email", "test@example.org")
        git("config", "commit.gpgsign", "false")
    }

    fun write(
        path: String,
        text: String
    ): Path {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        return file
    }

    fun commit(message: String = "test: add the files of the test\n\n- Add the files that the test needs") {
        git("add", "-A")
        git("commit", "-q", "--no-verify", "-m", message)
    }

    fun git(vararg args: String): String {
        val process =
            isolatedGit(root, args.toList())
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        check(
            process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0
        ) { "git ${args.toList()}: $output" }
        return output.trim()
    }

    companion object {
        private const val TIMEOUT = 60L

        /** Creates a bare repository in [dir], such as the remote of a push. */
        fun bare(dir: Path) {
            val process =
                isolatedGit(
                    dir,
                    listOf("init", "-q", "--bare", "-b", "main")
                ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) { "git init --bare: $output" }
        }
    }
}

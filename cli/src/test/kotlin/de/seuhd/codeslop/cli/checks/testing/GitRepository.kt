package de.seuhd.codeslop.cli.checks.testing

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** A throwaway Git repository for the tests of the checks, with commits of any author. */
class GitRepository private constructor(
    val root: Path
) {
    /** Commits the staged files, or an empty commit, as [email], and returns the id of the commit. */
    fun commit(
        email: String,
        message: String
    ): String {
        git(
            "-c",
            "user.name=test",
            "-c",
            "user.email=$email",
            "commit",
            "-q",
            "--allow-empty",
            "--cleanup=verbatim",
            "-m",
            message
        )
        return head()
    }

    /** Writes [text] to [path] and stages it. */
    fun write(
        path: String,
        text: String
    ): Path {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        git("add", "--", path)
        return file
    }

    fun branch(name: String) {
        git("switch", "-q", "-c", name, "HEAD~1")
    }

    fun switchAndMerge(
        target: String,
        branch: String
    ) {
        git("switch", "-q", target)
        git(
            "-c",
            "user.name=test",
            "-c",
            "user.email=test@example.org",
            "merge",
            "-q",
            "--no-ff",
            branch,
            "-m",
            "Merge branch $branch"
        )
    }

    fun head(): String = git("rev-parse", "HEAD").trim()

    fun git(vararg args: String): String {
        val process =
            ProcessBuilder(listOf("git", "-C", root.toString()) + args)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS) && process.exitValue() == 0) {
            "git ${args.joinToString(" ")}: $output"
        }
        return output
    }

    companion object {
        private const val TIMEOUT_SECONDS = 60L

        /** Creates a repository with the branch `main` in [root]. */
        fun init(root: Path): GitRepository {
            Files.createDirectories(root)
            return GitRepository(root).also { it.git("init", "-q", "-b", "main") }
        }
    }
}

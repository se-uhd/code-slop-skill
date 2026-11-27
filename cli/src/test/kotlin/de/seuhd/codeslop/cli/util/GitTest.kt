package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
    }

    @Test

class GitTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }

    /** Names that Git prints in C quotes unless it separates the paths with NUL. */
    private val quoted = listOf("src/ÄpfelTest.kt", "src/Quote\"Test.kt", "src/Back\\slashTest.kt", "src/Tab\tTest.kt")

    @Test
    fun `lists the tracked files with the names that Git quotes`() {
        quoted.forEach { repository.write(it, "x\n") }
        repository.commit()

        assertThat(Git.trackedFiles(repository.root)).containsExactlyInAnyOrderElementsOf(quoted)
    }

    @Test
    fun `gives up on a Git call that takes longer than its timeout`() {
        val monitor = Files.writeString(work.resolve("slow-monitor.sh"), "#!/bin/sh\nsleep 5\n")
        monitor.toFile().setExecutable(true)
        repository.git("config", "core.fsmonitor", monitor.toString())
        val started = System.nanoTime()

        val output = Git.run(repository.root, "status", "--porcelain", timeout = Duration.ofSeconds(1))

        assertThat(output).isNull()
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4))
    }

    @Test
    private val repository by lazy { Repository(work.resolve("repo")) }

    @Test
    fun `gives null outside a repository and for a missing directory`() {
        val outside = Files.createDirectories(work.resolve("plain"))

        assertThat(Git.run(outside, "rev-parse", "HEAD")).isNull()
        assertThat(Git.run(work.resolve("missing"), "--version")).isNull()
        assertThat(Git.toplevel(outside)).isNull()
    }

    @Test
    fun `gives the output of a command without its final line break`() {
        assertThat(Git.run(repository.root, "config", "user.name")).isEqualTo("Test")
    }

    @Test
    fun `finds the root and the common directory of a repository from a subdirectory`() {
        val sub = Files.createDirectories(repository.root.resolve("a/b"))

        assertThat(Git.toplevel(sub)).isEqualTo(repository.root)
        assertThat(Git.commonDir(sub)).isEqualTo(repository.root.resolve(".git"))
    }

    @Test
    fun `tells whether Git ignores a path`() {
        repository.write(".gitignore", "*.log\n")

        assertThat(Git.ignored(repository.root, "build.log")).isTrue()
        assertThat(Git.ignored(repository.root, "build.txt")).isFalse()
    }

    @Test
    fun `lists the changed and new files without the deleted and ignored ones`() {
        repository.write(".gitignore", "*.log\n")
        repository.write("changed.txt", "a")
        repository.write("deleted.txt", "a")
        repository.write("same.txt", "a")
        repository.commit()
        repository.write("changed.txt", "b")
        Files.delete(repository.root.resolve("deleted.txt"))
        repository.write("new/file.txt", "a")
        repository.write("build.log", "a")

        assertThat(Git.changedFiles(repository.root)).containsExactly("changed.txt", "new/file.txt")
    }

    @Test
    fun `lists the tracked files`() {
        repository.write("a.txt", "a")
        repository.write("b/c.txt", "a")
        repository.commit()
        repository.write("untracked.txt", "a")

        assertThat(Git.trackedFiles(repository.root)).containsExactly("a.txt", "b/c.txt")
    }

    @Test
    fun `lists no files outside a repository`() {
        val outside = Files.createDirectories(work.resolve("plain"))

        assertThat(Git.changedFiles(outside)).isEmpty()
        assertThat(Git.trackedFiles(outside)).isEmpty()
    }
}

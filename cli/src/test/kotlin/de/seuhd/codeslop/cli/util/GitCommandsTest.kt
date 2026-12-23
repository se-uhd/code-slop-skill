package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GitCommandsTest {
    @TempDir
    lateinit var work: Path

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
    fun `determines whether Git ignores a path`() {
        repository.write(".gitignore", "*.log\n")

        assertThat(Git.ignored(repository.root, listOf("build.log"))).containsExactly("build.log")
        assertThat(Git.ignored(repository.root, listOf("build.txt"))).isEmpty()
    }

    @Test
    fun `lists the tracked files`() {
        repository.write("a.txt", "a")
        repository.write("b/c.txt", "a")
        repository.commit()
        repository.write("untracked.txt", "a")

        assertThat(Git.paths(repository.root, "ls-files", "-z")).containsExactly("a.txt", "b/c.txt")
    }
}

package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** A folder among the path arguments of a command expands to the files below it, and a file stays as it is. */
class PathArgumentsTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `a folder of a repository gives its tracked and untracked files, without the ignored and the deleted ones`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(".gitignore", "*.log\n")
        repository.write("src/b/B.kt", "class B\n")
        repository.write("src/gone.kt", "val gone = 1\n")
        repository.commit()
        repository.write("src/a/A.kt", "class A\n")
        repository.write("src/a/run.log", "output\n")
        Files.delete(repository.root.resolve("src/gone.kt"))
        Files.createDirectories(repository.root.resolve("empty"))

        val files = PathArguments.files(repository.root, listOf("README.md", "src", "empty"))

        assertThat(files).containsExactly("README.md", "src/a/A.kt", "src/b/B.kt")
    }

    @Test
    fun `a folder whose name holds glob characters and a leading colon gives its own files`() {
        val repository = Repository(work.resolve("repo"))
        repository.write(":d*?[/A.kt", "class A\n")
        repository.write("dx/B.kt", "class B\n")
        repository.commit()

        assertThat(PathArguments.files(repository.root, listOf(":d*?["))).containsExactly(":d*?[/A.kt")
    }

    @Test
    fun `an absolute folder gives its files relative to the root`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("src/A.kt", "class A\n")

        val files = PathArguments.files(repository.root, listOf(repository.root.resolve("src").toString()))

        assertThat(files).containsExactly("src/A.kt")
    }

    @Test
    fun `a folder outside a repository gives every file below it`() {
        val root = Files.createDirectories(work.resolve("plain"))
        Files.createDirectories(root.resolve("docs/adr"))
        Files.writeString(root.resolve("docs/adr/001.md"), "# Decision\n")
        Files.writeString(root.resolve("docs/index.md"), "# Index\n")

        assertThat(PathArguments.files(root, listOf("docs"))).containsExactly("docs/adr/001.md", "docs/index.md")
    }

    @Test
    fun `no path stands for the whole repository, and a folder without files for no file`() {
        val root = Files.createDirectories(work.resolve("plain"))
        Files.createDirectories(root.resolve("empty"))

        assertThat(PathArguments.files(root, emptyList())).isNull()
        assertThat(PathArguments.files(root, listOf("empty"))).isEmpty()
    }
}

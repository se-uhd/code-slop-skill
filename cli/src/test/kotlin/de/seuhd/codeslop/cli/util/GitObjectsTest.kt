package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The object IDs of many names or files, which one Git process gives as the Git commands for one name or file do. */
class GitObjectsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    @Test
    fun `names many objects as rev-parse does, and none for a missing name or a name with a line break`() {
        repository.write("a.txt", "a\n")
        repository.commit()
        val names = listOf("HEAD^{tree}", "HEAD:a.txt", "HEAD:missing.txt", "HEAD\n:a.txt", "HEAD:a.txt")

        val objects = GitObjects.named(repository.root, names)

        assertThat(objects)
            .containsEntry("HEAD^{tree}", repository.git("rev-parse", "HEAD^{tree}"))
            .containsEntry("HEAD:a.txt", repository.git("rev-parse", "HEAD:a.txt"))
            .containsEntry("HEAD:missing.txt", null)
            .containsEntry("HEAD\n:a.txt", null)
            .hasSize(4)
        assertThat(GitObjects.named(repository.root, emptyList())).isEmpty()
        assertThat(GitObjects.named(work.resolve("missing"), listOf("HEAD"))).containsEntry("HEAD", null)
    }

    @Test
    fun `hashes many files as hash-object does, and none when one of them cannot be read`() {
        val a = repository.write("a.txt", "a\n")
        val b = repository.write("b.txt", "b\n")

        val both = GitObjects.hashes(repository.root, listOf(a, b))
        val missing = GitObjects.hashes(repository.root, listOf(a, repository.root.resolve("missing.txt")))

        assertThat(both)
            .isEqualTo(
                mapOf(
                    a to repository.git("hash-object", a.toString()),
                    b to repository.git("hash-object", b.toString())
                )
            )
        assertThat(missing.values).containsOnlyNulls().hasSize(2)
        assertThat(GitObjects.hashes(repository.root, emptyList())).isEmpty()
    }
}

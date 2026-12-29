package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The files in the tree of a revision, which `workaround` reads as the base of a change and `install-vendored-copy`
 * compares with the working tree.
 */
class GitTreeTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `reads a file of any size, and a blob that Git does not return as none or as a failure when strict`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("large.txt", "x".repeat(LARGE))
        repository.commit()
        repository.git("update-index", "--add", "--cacheinfo", "100644,${"1".repeat(HASH)},lost.txt")
        val written = repository.git("write-tree", "--missing-ok")
        repository.git("update-ref", "HEAD", repository.git("commit-tree", written, "-p", "HEAD", "-m", "test: lose"))
        val tree = GitTree(repository.root, "HEAD")

        assertThat(tree.bytes("large.txt", strict = true)).hasSize(LARGE)
        assertThat(tree.bytes("lost.txt")).isNull()
        assertThat(tree.bytes("missing.txt", strict = true)).isNull()
        assertThatThrownBy { tree.bytes("lost.txt", strict = true) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `fails on a listing that does not run, and reads a revision that does not exist as an empty tree`() {
        val repository = Repository(work.resolve("repo"))

        assertThat(GitTree(repository.root, "HEAD").bytes("a.txt")).isNull()
        assertThatThrownBy { GitTree(work.resolve("missing"), "HEAD").bytes("a.txt") }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `does not read a submodule or a link`() {
        val repository = Repository(work.resolve("repo"))
        repository.write("x", "target")
        repository.commit()
        val head = repository.git("rev-parse", "HEAD")
        repository.git("update-index", "--add", "--cacheinfo", "160000,$head,sub")
        repository.git("update-index", "--add", "--cacheinfo", "120000,${"1".repeat(HASH)},link")
        val written = repository.git("write-tree", "--missing-ok")
        val commit = repository.git("commit-tree", written, "-p", "HEAD", "-m", "test: add the entries")
        repository.git("update-ref", "HEAD", commit)
        val tree = GitTree(repository.root, "HEAD")

        assertThat(tree.bytes("sub", strict = true)).isNull()
        assertThat(tree.bytes("link", strict = true)).isNull()
        assertThat(tree.bytes("x")).isEqualTo("target".toByteArray())
    }

    @Test
    fun `holds the files whose content did not change, and none when Git cannot hash one of them`() {
        val repository = Repository(work.resolve("repo"))
        listOf("a.txt", "b.txt", "c.txt").forEach { repository.write(it, "$it\n") }
        repository.commit()
        repository.write("c.txt", "changed\n")
        repository.write("d.txt", "a.txt\n")
        val tree = GitTree(repository.root, "HEAD")

        assertThat(tree.held(listOf("a.txt", "b.txt", "c.txt", "d.txt"))).containsExactlyInAnyOrder("a.txt", "b.txt")
        Files.delete(repository.root.resolve("b.txt"))
        assertThat(tree.held(listOf("a.txt", "b.txt"))).isEmpty()
    }

    private companion object {
        const val LARGE = 2_000_001
        const val HASH = 40
    }
}

package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class GitBlobsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }

    @Test
    fun `counts a blob as binary by a NUL in its first 8,000 bytes, and fails for a missing blob`() {
        val files =
            mapOf(
                "first.bin" to "\u0000one\n",
                "last.bin" to "a".repeat(7999) + "\u0000",
                "after.txt" to "a".repeat(8000) + "\u0000",
                "large.txt" to "a\n".repeat(1_000_000) + "\u0000",
                "empty.txt" to ""
            )
        files.forEach(repository::write)
        repository.git("add", "-A")
        val ids = files.keys.associateWith { repository.git("rev-parse", ":$it") }

        val binary = GitBlobs.binary(repository.root, ids.values + ids.values)

        assertThat(binary).containsExactlyInAnyOrder(ids["first.bin"], ids["last.bin"])
        assertThat(GitBlobs.binary(repository.root, listOf(ids.getValue("first.bin"), "0".repeat(40)))).isNull()
        assertThat(GitBlobs.binary(repository.root, emptyList())).isEmpty()
    }

    @Test
    @Timeout(value = SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `fails for a missing blob before a large one without waiting for Git to write the large one`() {
        repository.write("large.txt", "a\n".repeat(1_000_000))
        repository.git("add", "-A")
        val large = repository.git("rev-parse", ":large.txt")

        assertThat(GitBlobs.binary(repository.root, listOf("0".repeat(40), large))).isNull()
    }

    private companion object {
        const val SECONDS = 30L
    }
}

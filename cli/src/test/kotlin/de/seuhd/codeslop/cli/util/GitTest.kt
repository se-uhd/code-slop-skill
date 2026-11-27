package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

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
    fun `lists the changed and the new files with the names that Git quotes`() {
        repository.write(quoted[0], "x\n")
        repository.commit()
        repository.write(quoted[0], "y\n")
        quoted.drop(1).forEach { repository.write(it, "x\n") }

        assertThat(Git.changedFiles(repository.root)).containsExactlyInAnyOrderElementsOf(quoted)
    }
}

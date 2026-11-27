package de.seuhd.codeslop.cli.util

import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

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
}

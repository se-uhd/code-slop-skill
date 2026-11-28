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

    private val quoted = listOf("src/ÄpfelTest.kt", "src/Quote\"Test.kt", "src/Back\\slashTest.kt", "src/Tab\tTest.kt")

    @Test
    fun `lists the paths of a command with -z with the names that Git quotes`() {
        quoted.forEach { repository.write(it, "x\n") }
        repository.commit()

        assertThat(Git.paths(repository.root, "ls-files", "-z")).containsExactlyInAnyOrderElementsOf(quoted)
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
    fun `names the ignored paths among many in one call, also those that Git quotes`() {
        repository.write(".gitignore", "*.log\n")
        repository.write("tracked.log", "x\n")
        repository.git("add", "-f", "tracked.log")

        val ignored =
            Git.ignored(
                repository.root,
                listOf("a.txt", "b.log", "\u00c4pfel.log", "tracked.log", "Tab\t.log")
            )

        assertThat(ignored).containsExactlyInAnyOrder("b.log", "\u00c4pfel.log", "Tab\t.log")
        assertThat(Git.ignored(repository.root, listOf("a.txt"))).isEmpty()
    }
}

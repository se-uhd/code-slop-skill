package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** The files of the state of the hooks, which the hooks of parallel calls share under a lock. */
class StateFilesTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `releases the lock after an action, also after one that fails, so that the next call gets it`() {
        val dir = work.resolve("state")

        val first = StateFiles.locked(dir, "state.lock") { 1 }
        assertThatThrownBy { StateFiles.locked(dir, "state.lock") { error("stopped") } }.hasMessage("stopped")
        val next = StateFiles.locked(dir, "state.lock") { 2 }

        assertThat(listOf(first, next)).containsExactly(1, 2)
    }

    @Test
    fun `holds the lock while the action runs`() {
        val dir = work.resolve("state")

        StateFiles.locked(dir, "state.lock") {
            FileChannel.open(dir.resolve("state.lock"), StandardOpenOption.WRITE).use { channel ->
                assertThatThrownBy { channel.tryLock() }.isInstanceOf(OverlappingFileLockException::class.java)
            }
        }
    }
}

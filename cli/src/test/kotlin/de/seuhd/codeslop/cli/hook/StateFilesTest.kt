package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.support.javaProcess
import de.seuhd.codeslop.cli.support.killedWhen
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.readText

/** Replaces a state file with a text of a given length, so that a test can kill the JVM while the call writes. */
object ReplaceStateFile {
    /** Replaces the file of the first argument with as many characters as the second argument gives. */
    @JvmStatic
    fun main(args: Array<String>) = StateFiles.replace(Path.of(args[0]), "x".repeat(args[1].toInt()))
}

/** The state files, which commands that run in parallel share under a lock. */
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
    fun `leaves no temporary file when the move onto the file fails`() {
        val dir = Files.createDirectories(work.resolve("state"))
        val blocked = Files.createDirectories(dir.resolve("a.json"))
        Files.writeString(blocked.resolve("inner"), "x")

        assertThatThrownBy { StateFiles.replace(blocked, "new") }.isInstanceOf(IOException::class.java)

        val names = Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() }
        assertThat(names).containsExactly("a.json")
    }

    @Test
    fun `replaces the file with its text`() {
        val dir = Files.createDirectories(work.resolve("state"))
        val file = Files.writeString(dir.resolve("a.json"), "old")

        StateFiles.replace(file, "new")

        val names = Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() }
        assertThat(names).containsExactly("a.json")
        assertThat(file.readText()).isEqualTo("new")
    }

    @Test
    fun `leaves no temporary file after the call that follows a call that a kill ended before its move`() {
        val dir = Files.createDirectories(work.resolve("state"))
        val file = Files.writeString(dir.resolve("a.json"), "old")
        val replace = javaProcess(listOf(ReplaceStateFile::class.java.name, "$file", "$LARGE"))
        val temporary = { name: String -> name != "a.json" }
        val left = (1..ATTEMPTS).firstNotNullOfOrNull { replace.killedWhen(dir, TIMEOUT, temporary).ifEmpty { null } }

        StateFiles.replace(file, "new")

        val names = Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() }
        assertThat(left).containsExactly("a.json.tmp")
        assertThat(names).containsExactly("a.json")
        assertThat(file.readText()).isEqualTo("new")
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

    private companion object {
        const val LARGE = 20_000_000
        const val ATTEMPTS = 5
        const val TIMEOUT = 60L
    }
}

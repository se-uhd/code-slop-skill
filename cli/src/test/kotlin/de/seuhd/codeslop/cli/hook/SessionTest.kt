package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant

/**
 * The states of the sessions in the code-slop folder, which have no expiry, and which a user can delete at any time
 * (ADR 017).
 */
class SessionTest {
    @TempDir
    lateinit var dir: Path

    private fun states(): List<Path> =
        Files.list(dir).use { files -> files.filter { it.fileName.toString().startsWith("session-") }.toList() }

    @Test
    fun `keeps the state of another session however old, and deletes a state without values`() {
        Session(dir, "old").update { it.copy(reported = listOf("a")) }
        val old = states().single()
        Files.setLastModifiedTime(old, FileTime.from(Instant.EPOCH))

        Session(dir, "new").update { it.copy(reported = listOf("b")) }
        val both = states()
        Session(dir, "new").update { Session.Record() }

        assertThat(both).hasSize(2).contains(old)
        assertThat(states()).containsExactly(old)
    }
}

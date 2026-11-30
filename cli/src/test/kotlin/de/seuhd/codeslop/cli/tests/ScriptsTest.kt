package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` and `skip-without-reason` count the words of every script, also of a script without spaces
 * between its words.
 */
class ScriptsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `counts the words of Cyrillic, Greek, and Japanese texts`() {
        assertThat(
            listOf("Файл не найден на диске", "Το αρχείο λείπει", "ファイルがない", "a b", "x9 7 ?").map(Phrases::words)
        ).containsExactly(5, 3, 4, 2, 1)
    }

    @Test
    fun `finds a text of another script that the production code spells out as well`() {
        val production =
            mapOf("src/main/kotlin/Messages.kt" to "val missing = \"Файл не найден на диске\"\nval jp = \"ファイルがない\"\n")
        val text =
            """
            @Test
            fun messages() {
                assertEquals("Файл не найден на диске", missing())
                assertEquals("ファイルがない", japanese())
            }
            """.trimIndent()

        assertThat(
            scan.errors("repeats-production-text", "src/test/kotlin/MessagesTest.kt", text, production)
        ).containsExactly(3, 4)
    }

    @Test
    fun `takes a reason of a disabled test in another script`() {
        val text =
            """
            import org.junit.jupiter.api.Disabled

            @Disabled("Ждёт исправления сервиса")
            @Test
            fun later() {
            }
            """.trimIndent()

        assertThat(scan.errors("skip-without-reason", "src/test/kotlin/LaterTest.kt", text)).isEmpty()
    }
}

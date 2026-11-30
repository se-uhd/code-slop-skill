package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `boundary-from-production-constant` finds a constant of a limit by a word of a limit anywhere in its name, not only
 * by the prefix MAX_ or MIN_.
 */
class LimitWordsTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds the words of a limit at any place of the name of a constant`() {
        val production =
            "package shop\n\nobject Limits {\n    const val MAX_TITLE = 5\n    const val MAXIMUM_NAME = 9\n" +
                "    const val NAME_LENGTH_MAX = 9\n    const val TITLE_LIMIT = 9\n    const val maxNote = 9\n" +
                "    const val MINUTES_PER_HOUR = 60\n    const val MAX_ADVICE = \"Split the text.\"\n" +
                "    const val MAX_NOTE: String = \"Keep it short.\"\n}\n"
        val text =
            """
            import shop.Limits

            val a = Limits.MAX_TITLE + 1
            val b = Limits.MAXIMUM_NAME + 1
            val c = Limits.NAME_LENGTH_MAX + 1
            val d = Limits.TITLE_LIMIT + 1
            val e = Limits.maxNote + 1
            val f = Limits.MINUTES_PER_HOUR + 1
            val g = Limits.MAX_ADVICE + "!"
            val h = Limits.MAX_NOTE + "!"
            """.trimIndent()

        val lines =
            RepositoryScan(root).errors(
                "boundary-from-production-constant",
                "src/test/kotlin/LimitsTest.kt",
                text,
                mapOf("src/main/kotlin/Limits.kt" to production)
            )

        assertThat(lines).containsExactly(3, 4, 5, 6, 7)
    }

    @Test
    fun `adds the prefixes of a repository and keeps the other constants out`() {
        val production = "package shop\n\nobject Limits {\n    const val CAP_ITEMS = 5\n    const val ITEMS = 9\n}\n"
        val text = "import shop.Limits\n\nval a = Limits.CAP_ITEMS + 1\nval b = Limits.ITEMS + 1\n"
        val config =
            Config(
                mapOf(
                    "tests" to
                        mapOf(
                            "rules" to mapOf("boundary-from-production-constant" to mapOf("prefixes" to listOf("CAP_")))
                        )
                )
            )

        val lines =
            RepositoryScan(root, config).errors(
                "boundary-from-production-constant",
                "src/test/kotlin/LimitsTest.kt",
                text,
                mapOf("src/main/kotlin/Limits.kt" to production)
            )

        assertThat(lines).containsExactly(3)
    }
}

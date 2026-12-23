package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Junit5DisabledWithoutReasonTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `reads the name of an annotation after its use-site target`() {
        val text =
            """
            class CartTest {
                @get:Disabled
                val total get() = 1

                @get:Disabled("the price service is down")
                val price get() = 2
            }
            """.trimIndent()

        val lines = Detection(root).lines(Junit5DisabledWithoutReason(), "src/test/kotlin/CartTest.kt", text)

        assertThat(lines).containsExactly(2)
    }

    @Test
    fun `reads a reason in a template as written, and refuses an empty reason`() {
        val text =
            "import org.junit.jupiter.api.Assumptions.assumeTrue\n" +
                "import org.junit.jupiter.api.Disabled\n\n" +
                "class CartTest {\n" +
                $$"    @Disabled(\"${ISSUE_URL}\")\n" +
                $$"    fun total() = assumeTrue(false, \"Needs ${ENV_NAME}\")\n\n" +
                "    @Disabled(\"\")\n" +
                "    fun price() = Unit\n" +
                "}\n"

        val lines = Detection(root).lines(Junit5DisabledWithoutReason(), "src/test/kotlin/CartTest.kt", text)

        assertThat(lines).containsExactly(8)
    }
}

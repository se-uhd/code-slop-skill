package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The detectors of AssertJ read a call as an entry of AssertJ only when the imports resolve its name to AssertJ. */
class AssertjEntriesTest {
    @TempDir
    lateinit var root: Path

    private val path = "src/test/kotlin/StatusTest.kt"

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `leaves out a helper of the tests and the assertions of Hamcrest and Truth`() {
        val text =
            """
            import org.assertj.core.api.Assertions.assertThat
            import org.hamcrest.MatcherAssert
            import org.hamcrest.Matchers.containsString
            import com.google.common.truth.Truth
            import com.google.common.truth.Truth.assertThat as truth

            class StatusTest {
                @Test
                fun status() {
                    assertThatStatusIs(response, 200)
                    MatcherAssert.assertThat(body, containsString("ok"))
                    Truth.assertThat(body)
                    truth(body)
                    assertThat(body)
                }
            }
            """.trimIndent()

        assertThat(scan.errors("neverfail-test", path, text)).containsExactly(14)
    }

    @Test
    fun `takes a name that no import binds after a star import, and a member of soft assertions`() {
        val text =
            """
            import org.assertj.core.api.Assertions.*
            import org.assertj.core.api.SoftAssertions.assertSoftly

            class StatusTest {
                @Test
                fun status() {
                    assertThat(body)
                    assertThat(body, equalTo("ok"))
                    assertSoftly { softly -> softly.assertThat(body) }
                    assertThatStatusIs(response)
                    assertThatThrownBy { order(-1) }
                }
            }
            """.trimIndent()
        val bound = "import com.google.common.truth.Truth.assertThat\n$text"

        assertThat(scan.errors("neverfail-test", path, text)).containsExactly(7, 9, 11)
        assertThat(scan.errors("neverfail-test", path, bound)).containsExactly(10, 12)
    }
}

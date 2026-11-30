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
    fun `leaves out a helper of the tests and the assertion of Hamcrest`() {
        val text =
            """
            import org.assertj.core.api.Assertions.assertThat
            import org.hamcrest.MatcherAssert
            import org.hamcrest.Matchers.containsString
            import com.google.common.truth.Truth.assertThat as truth

            class StatusTest {
                @Test
                fun status() {
                    assertThatStatusIs(response, 200)
                    MatcherAssert.assertThat(body, containsString("ok"))
                    truth(body)
                    assertThat(body)
                }
            }
            """.trimIndent()

        assertThat(scan.errors("assertion-without-check", path, text)).containsExactly(12)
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

        assertThat(scan.errors("assertion-without-check", path, text)).containsExactly(7, 9, 11)
    }

    @Test
    fun `reads the chain of an entry of AssertJ under an alias as a value in runner-skips-test-form`() {
        val text =
            """
            import org.assertj.core.api.Assertions.assertThat as expectThat
            import org.junit.jupiter.api.Test

            class StatusTest {
                @Test
                fun status() = expectThat(code()).isEqualTo(200)

                @Test
                fun other() = assertThat(code()).isEqualTo(200)
            }
            """.trimIndent()

        assertThat(scan.errors("runner-skips-test-form", path, text)).containsExactly(6)
        assertThat(scan.candidates("runner-skips-test-form", path, text)).containsExactly(9)
    }
}

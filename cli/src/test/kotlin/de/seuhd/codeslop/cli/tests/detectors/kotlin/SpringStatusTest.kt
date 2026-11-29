package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `weak-assertion-of-known-value` finds the status matchers of Spring in the profile of Spring, also in a test that
 * does not import AssertJ.
 */
class SpringStatusTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds a status class of MockMvc and of WebTestClient without AssertJ`() {
        val text =
            """
            import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

            class StatusTest {
                @Test
                fun status() {
                    mockMvc.perform(get("/orders/7")).andExpect(status().is2xxSuccessful())
                    mockMvc.perform(get("/orders/7")).andExpect(status().isOk())
                    client.get().uri("/orders/7").exchange().expectStatus().is4xxClientError()
                }
            }
            """.trimIndent()

        assertThat(
            RepositoryScan(root).candidates("weak-assertion-of-known-value", "src/test/kotlin/StatusTest.kt", text)
        ).containsExactly(6, 8)
    }
}

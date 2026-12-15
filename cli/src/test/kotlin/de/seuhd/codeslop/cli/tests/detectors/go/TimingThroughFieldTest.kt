package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `sets-unit-configuration` finds an exported timing field inside an unexported field of the unit, whatever the name of
 * the unexported field.
 */
class TimingThroughFieldTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds the timeout of the client of a service through a field of any name`() {
        val text =
            """
            package shop

            func TestClient(t *testing.T) {
            	c := NewClient()
            	c.http.Timeout = 50 * time.Millisecond
            	c.httpClient.Timeout = 50 * time.Millisecond
            	c.transport.client.ReadTimeout = time.Second
            	client := &http.Client{}
            	client.Timeout = time.Second
            	http.DefaultClient.Timeout = time.Second
            	c.Settings.Timeout = time.Second
            }
            """.trimIndent()

        assertThat(
            RepositoryScan(root).errors("sets-unit-configuration", "client_test.go", text)
        ).containsExactly(5, 6, 7)
    }
}

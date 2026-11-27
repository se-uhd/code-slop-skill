package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GoLogInsteadOfFailureTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `finds the body of an if past the composite literals of its condition`() {
        val text =
            """
            func TestTotal(t *testing.T) {
                if !reflect.DeepEqual(got, []int{1, 2}) {
                    t.Logf("got %v", got)
                }
                if want := []int{1}; len(got) != len(want) {
                    t.Log("length")
                } else if got[0] != (Item{ID: 1}).ID {
                    t.Log("first")
                }
                if !reflect.DeepEqual(got, []int{1}) {
                    t.Errorf("got %v", got)
                }
            }
            """.trimIndent()

        assertThat(Detection(root).lines(GoLogInsteadOfFailure(), "cart_test.go", text)).containsExactly(2, 5)
    }
}

package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` compares the condition of an assertion, not its message, in Python `assert` statements and
 * in shell scripts.
 */
class AssertionMessagesTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `reads the condition of an assert statement of Python and leaves out its message`() {
        val production =
            mapOf(
                "shop/plan.py" to
                    "TEXTS = [\"the turn of the student has to go\", \"the order is empty\", \"the order was paid\"]\n"
            )
        val text =
            """
            def test_plan():
                assert removed(plan) > 2.5, "the turn of the student has to go"
                assert "the order is empty" in message()
                assert "the order was paid" not in message()
                assert ("the order was paid" not in message())
                assert (total == 3), "the order is empty"
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "tests/test_plan.py", text, production)).containsExactly(3)
    }

    @Test
    fun `compares the first two arguments of a helper of the shell and every argument of bats-assert`() {
        val production =
            mapOf(
                "bin/order.sh" to
                    "echo \"the order is empty\"\necho \"the message of the order is wrong\"\n" +
                    "echo \"the order is new\"\n"
            )
        val text =
            $$"""
            @test "names the order" {
                run printf "the order is new"
                run order; assert_eq "$output" "the order is empty" "the message of the order is wrong"
                assert_output --partial "the message of the order is wrong"
                refute_output "the order is empty"
            }
            """.trimIndent()

        assertThat(scan.errors("repeats-production-text", "test/order.bats", text, production)).containsExactly(3, 4)
    }
}

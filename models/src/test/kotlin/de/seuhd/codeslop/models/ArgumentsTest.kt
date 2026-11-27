package de.seuhd.codeslop.models

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ArgumentsTest {
    private val usage = "tool <write|check> <in> <out> [--task=<task>]"

    private fun parse(vararg args: String) = Arguments.parse(arrayOf(*args), 2, setOf("task"), usage)

    @Test
    fun `parse separates the mode, the positional arguments, and the options`() {
        val arguments = parse("check", "in", "--task=:docs:write", "out")

        assertThat(arguments.mode).isEqualTo("check")
        assertThat(arguments.positional).containsExactly("in", "out")
        assertThat(arguments.option("task", ":models:write")).isEqualTo(":docs:write")
    }

    @Test
    fun `option returns the default when the arguments do not set the option`() {
        assertThat(parse("write", "in", "out").option("task", ":models:write")).isEqualTo(":models:write")
    }

    @Test
    fun `parse refuses a mode other than write and check`() {
        assertThatThrownBy { parse("draw", "in", "out") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("Usage: $usage")
    }

    @Test
    fun `parse refuses a missing positional argument`() {
        assertThatThrownBy { parse("write", "in") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("Usage: $usage")
    }

    @Test
    fun `parse refuses an unknown option and an option without a value`() {
        assertThatThrownBy { parse("write", "in", "out", "--color=red") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("Unknown option --color=red. Usage: $usage")
        assertThatThrownBy { parse("write", "in", "out", "--task") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("Unknown option --task. Usage: $usage")
    }
}

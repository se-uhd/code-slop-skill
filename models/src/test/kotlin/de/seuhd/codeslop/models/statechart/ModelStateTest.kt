package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ModelStateTest {
    @Test
    fun `parseModelState reads the line of a model with one variable, which has no conjunction`() {
        val state = parseModelState("\n  count = 2\n\n")

        assertThat(state.values).containsExactlyEntriesOf(mapOf("count" to TlaValue.IntValue(2)))
    }

    @Test
    fun `parseModelState reads each variable of a state and skips the empty lines`() {
        val state = parseModelState("\n/\\ paid = TRUE\n\n/\\ note = \"a = b\"")

        assertThat(state.values.keys).containsExactly("paid", "note")
        assertThat(state["note"].string).isEqualTo("a = b")
    }

    @Test
    fun `parseModelState fails for a line without an assignment`() {
        assertThatThrownBy { parseModelState("/\\ count = 1\n/\\ paid") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("paid")
    }

    @Test
    fun `get fails and names the variables of the state for an unknown variable`() {
        val state = parseModelState("/\\ count = 1")

        assertThatThrownBy { state["amount"] }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("amount")
            .hasMessageContaining("[count]")
    }
}

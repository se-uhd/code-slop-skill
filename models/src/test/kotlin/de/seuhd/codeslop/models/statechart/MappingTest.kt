package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** Stands for the annotation that an app defines for the functions that take the steps of a model. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Action(
    vararg val names: String
)

/** Stands for a port of an app whose functions take the steps of a model of a counter. */
interface CounterPort {
    @Action("Up", "RefuseUp")
    fun up(by: Int = 1)

    @Action("Reset")
    fun reset()

    fun count(): Int
}

/** Stands for a second port whose function takes a step of the same model. */
interface AuditPort {
    @Action("Reset")
    fun clear()
}

class MappingTest {
    @Test
    fun `nextActions reads the disjuncts of Next up to the first empty line`() {
        val module = "---- MODULE Counter ----\nInit == x = 0\nNext == Up\n    \\/ Reset\n\nSpec == Init\n===="

        assertThat(nextActions(module)).containsExactlyInAnyOrder("Up", "Reset")
    }

    @Test
    fun `nextActions fails for a module without Next`() {
        assertThatThrownBy { nextActions("---- MODULE Counter ----\nInit == x = 0\n====") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Next ==")
    }

    @Test
    fun `functionNames leaves out the bridge that a default argument adds`() {
        assertThat(functionNames(CounterPort::class.java)).containsExactlyInAnyOrder("up", "reset", "count")
    }

    @Test
    fun `annotatedActions gives each action the functions that name it`() {
        val ports = listOf(CounterPort::class.java, AuditPort::class.java)

        val actions = annotatedActions(ports, Action::class.java) { it.names }

        assertThat(actions).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Up" to sortedSetOf("CounterPort.up"),
                "RefuseUp" to sortedSetOf("CounterPort.up"),
                "Reset" to sortedSetOf("AuditPort.clear", "CounterPort.reset")
            )
        )
    }
}

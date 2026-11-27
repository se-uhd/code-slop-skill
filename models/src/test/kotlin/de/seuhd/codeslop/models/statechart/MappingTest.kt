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

/** Stands for a port that a port of the model inherits from. */
interface AdminPort {
    fun wipeAll()
}

/** Stands for a port with an overload that takes no step and a function that it inherits. */
interface CoffeePort : AdminPort {
    @Action("AddCoffee")
    fun addCoffee(user: Int)

    fun addCoffee(
        user: Int,
        delta: Int
    )
}

/** Stands for a service class with a private helper. */
open class CounterService {
    /** Returns the count after [count]. */
    open fun up(count: Int): Int = step(count)

    private fun step(count: Int): Int = count + 1
}

/** Stands for a port with a function that only its module can call. */
abstract class InternalPort {
    internal abstract fun inside()
}

class MappingTest {
    @Test
    fun `nextActions reads the whole definition of Next, across empty lines and comments`() {
        val module =
            "---- MODULE Counter ----\nInit == x = 0\nNext ==\n    \\/ Up \\* a user\n\n    (* an admin *)\n" +
                "    \\/ Reset\n\nSpec == Init\n===="

        assertThat(nextActions(module)).containsExactlyInAnyOrder("Up", "Reset")
    }

    @Test
    fun `nextActions reads the actions with parameters below an existential quantifier`() {
        val module =
            "Next ==\n    \\/ \\E r \\in Requests :\n          \\/ Read(r) \\/ Commit(r)\n    \\/ Finished\n===="

        assertThat(nextActions(module)).containsExactlyInAnyOrder("Read", "Commit", "Finished")
    }

    @Test
    fun `nextActions fails for a disjunct that is not an action`() {
        assertThatThrownBy { nextActions("Next == Up \\/ x' = x + 1\n====") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("x' = x + 1")
    }

    @Test
    fun `nextActions reads a definition of Next that starts with a disjunction`() {
        val module = "---- MODULE Counter ----\nNext ==\n    \\/ Up\n    \\/ Reset\n\n===="

        assertThat(nextActions(module)).containsExactlyInAnyOrder("Up", "Reset")
    }

    @Test
    fun `nextActions fails for a module without Next`() {
        assertThatThrownBy { nextActions("---- MODULE Counter ----\nInit == x = 0\n====") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Next ==")
    }

    @Test
    fun `functionNames gives the signature of each function and leaves out the bridge of a default argument`() {
        assertThat(functionNames(CounterPort::class.java)).containsExactlyInAnyOrder("up(int)", "reset()", "count()")
    }

    @Test
    fun `functionNames tells overloads apart and includes the inherited functions`() {
        assertThat(functionNames(CoffeePort::class.java))
            .containsExactlyInAnyOrder("addCoffee(int)", "addCoffee(int,int)", "wipeAll()")
    }

    @Test
    fun `functionNames leaves out private functions and the functions of Object`() {
        assertThat(functionNames(CounterService::class.java)).containsExactly("up(int)")
    }

    @Test
    fun `functionNames fails for a name that the compiler mangled`() {
        assertThatThrownBy { functionNames(InternalPort::class.java) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("inside")
    }

    @Test
    fun `annotatedActions gives each action the functions that name it`() {
        val ports = listOf(CounterPort::class.java, AuditPort::class.java)

        val actions = annotatedActions(ports, Action::class.java) { it.names }

        assertThat(actions).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Up" to sortedSetOf("CounterPort.up(int)"),
                "RefuseUp" to sortedSetOf("CounterPort.up(int)"),
                "Reset" to sortedSetOf("AuditPort.clear()", "CounterPort.reset()")
            )
        )
    }

    @Test
    fun `annotatedActions names the annotated overload by its signature`() {
        val actions = annotatedActions(listOf(CoffeePort::class.java), Action::class.java) { it.names }

        assertThat(actions).containsExactlyEntriesOf(mapOf("AddCoffee" to sortedSetOf("CoffeePort.addCoffee(int)")))
    }
}

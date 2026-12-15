// ADR-002 the tests read these ports only through reflection, so Qodana reports their functions as unused
@file:Suppress("unused")

package de.seuhd.codeslop.models.statechart

/** Stands for the annotation that an application puts on the functions that take the steps of a model. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Action(
    vararg val names: String
)

/** Stands for an application port with functions that take the steps of a counter model. */
interface CounterPort {
    @Action("Up", "RefuseUp")
    fun up(by: Int = 1)

    @Action("Reset")
    fun reset()

    fun count(): Int
}

/** Stands for a second port with a function that takes a step of the same model. */
interface AuditPort {
    @Action("Reset")
    fun clear()
}

/** Stands for a port that [CoffeePort] extends. */
interface AdminPort {
    fun wipeAll()
}

/** Stands for a port with an inherited function and an overload without an [Action]. */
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

/** Stands for a port with an `internal` function. */
abstract class InternalPort {
    internal abstract fun inside()
}

// The code of the app that the examples of the section "Read the places of a bound" use.
package de.seuhd.codeslop.models.guide.read_the_places_of_a_bound

import de.seuhd.codeslop.models.alloy.AlloyModel
import kotlin.reflect.KClass

class Schema

sealed interface Place {
    fun read(schema: Schema): Any = TODO()

    class Constant(val name: String, val value: Any) : Place

    class Annotation(val type: KClass<*>, val property: String, val attribute: Attribute) : Place

    class Column(val table: String, val column: String) : Place

    class Constraint(val type: KClass<*>, val property: String, val attribute: ConstraintAttribute) : Place

    enum class Attribute { MAX_LENGTH }

    enum class ConstraintAttribute { SIZE_MAX }
}

class User {
    companion object {
        const val MAX_LOGIN_NAME_LENGTH = 255
    }
}

class UserDto

val SCHEMA: Schema get() = TODO()

val MODEL: AlloyModel get() = TODO()

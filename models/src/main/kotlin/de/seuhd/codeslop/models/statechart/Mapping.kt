package de.seuhd.codeslop.models.statechart

import java.lang.reflect.Method
import java.lang.reflect.Modifier

private val NEXT = Regex("""(?m)^Next\s*==""")

private val QUANTIFIERS = Regex("""^(\\E\s[^:]*:\s*)+""")

private val ACTION = Regex("""^([A-Za-z_]\w*)\s*(\(.*\))?$""", RegexOption.DOT_MATCHES_ALL)

/**
 * Returns the action names in the next-state relation of a TLA+ module, that is, the disjuncts of `Next ==` up to the
 * next line that starts in column 1. For `Next == AddCoffee \/ Undo`, they are `AddCoffee` and `Undo`. An action may
 * take parameters below an existential quantifier, as in `\E r \in R : A(r)`.
 *
 * @param module the source of the TLA+ module
 * @throws IllegalArgumentException if the module does not define `Next` or a disjunct of `Next` is not an action
 */
fun nextActions(module: String): Set<String> {
    val text = withoutComments(module)
    val start = requireNotNull(NEXT.find(text)) { "The module does not define `Next ==` at the start of a line." }
    val lines = text.substring(start.range.last + 1).lines()
    val definition =
        listOf(lines.first()) +
            lines.drop(1).takeWhile { it.isBlank() || it.first().isWhitespace() || it.startsWith("\\/") }
    return definition
        .joinToString("\n")
        .split("\\/")
        .map { it.trim().replace(QUANTIFIERS, "").trim() }
        .filter { it.isNotEmpty() }
        .map { disjunct ->
            val action =
                requireNotNull(ACTION.matchEntire(disjunct)) {
                    "The disjunct `$disjunct` of Next is not an action. Give it a name, such as `AddCoffee \\/ Undo`."
                }
            action.groupValues[1]
        }.toSet()
}

/**
 * Returns the signatures of the public functions that [type] declares or inherits, such as `addCoffee(int,int)`, so
 * that overloads differ. It leaves out the functions of `Object`, static functions, and the functions that the
 * compiler generates, such as the bridge for a default argument.
 *
 * @param type an interface or a class of the application
 * @throws IllegalArgumentException if the compiler mangled a function name, as it does for an `internal` function
 */
fun functionNames(type: Class<*>): Set<String> = functions(type).map { signature(it) }.toSet()

/**
 * Returns the functions of [types] that carry [annotation], by each action name that the annotation lists, such as
 * `CoffeeService.undo(UUID)` under both `Undo` and `RefuseUndo`. The application defines the annotation, so that its
 * code does not depend on this library.
 *
 * @param types the interfaces or classes with the functions that take the steps of the model
 * @param annotation the annotation with which the application lists the actions of a function
 * @param actions reads the action names from an annotation
 * @return each function as `Type.signature`, with the signature of [functionNames], by action name
 */
fun <A : Annotation> annotatedActions(
    types: Collection<Class<*>>,
    annotation: Class<A>,
    actions: (A) -> Array<out String>
): Map<String, Set<String>> =
    types
        .flatMap { type ->
            functions(type).flatMap { method ->
                val names = method.getAnnotation(annotation)?.let(actions).orEmpty()
                names.map { it to "${type.simpleName}.${signature(method)}" }
            }
        }.groupBy({ it.first }, { it.second })
        .mapValues { (_, functions) -> functions.toSortedSet() }

private val OBJECT_FUNCTIONS =
    Any::class.java.methods
        .map { signature(it) }
        .toSet()

private fun functions(type: Class<*>): List<Method> =
    type.methods
        .filterNot { it.isSynthetic || it.isBridge || Modifier.isStatic(it.modifiers) }
        .filterNot { signature(it) in OBJECT_FUNCTIONS }
        .onEach {
            require('$' !in it.name) {
                "The compiler mangled the name of the function ${it.name} in ${type.name}, as it does for an " +
                    "internal function, so a test cannot list it in a table. Make the function public or leave out " +
                    "the type."
            }
        }

private fun signature(method: Method): String =
    "${method.name}(${method.parameterTypes.joinToString(",") { it.simpleName }})"

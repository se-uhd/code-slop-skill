package de.seuhd.codeslop.models.statechart

import java.lang.reflect.Method
import java.lang.reflect.Modifier

private val NEXT = Regex("""(?m)^Next\s*==""")

private val QUANTIFIERS = Regex("""^(\\E\s[^:]*:\s*)+""")

private val ACTION = Regex("""^([A-Za-z_]\w*)\s*(\(.*\))?$""", RegexOption.DOT_MATCHES_ALL)

/**
 * Returns the names of the actions of the next-state relation of a TLA+ module: the disjuncts of the definition
 * `Next ==` up to the next line that starts in its first column. They are `AddCoffee` and `Undo` for
 * `Next == AddCoffee \/ Undo`. An action may take parameters below an existential quantifier, as in
 * `\E r \in R : A(r)`.
 *
 * @param module the source of the TLA+ module
 * @throws IllegalArgumentException if the module has no `Next` or a disjunct of it is not an action
 */
fun nextActions(module: String): Set<String> {
    val text = withoutComments(module)
    val start = requireNotNull(NEXT.find(text)) { "The module has no definition `Next ==` at the start of a line." }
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
 * Returns the signature of each public function of [type] and of the functions that it inherits, such as
 * `addCoffee(int,int)`, so that two overloads differ. It leaves out the functions of `Object`, static functions, and
 * the functions that the compiler adds, such as the bridge of a default argument.
 *
 * @param type an interface or a class of the code
 * @throws IllegalArgumentException if the compiler changed the name of a function, as for an `internal` function
 */
fun functionNames(type: Class<*>): Set<String> = functions(type).map { signature(it) }.toSet()

/**
 * Returns the functions of [types] that the annotation [annotation] marks, by the name of each action that the
 * annotation gives, such as `CoffeeService.undo(UUID)` for the actions `Undo` and `RefuseUndo`. The app defines the
 * annotation, so that its code does not depend on this library.
 *
 * @param types the interfaces or classes whose functions take the steps of the model
 * @param annotation the annotation of the app that names the actions of a function
 * @param actions returns the names of the actions of an annotation
 * @return each function as `Type.signature`, with the signature of [functionNames], by the name of its action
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
                "The compiler changed the name of the function ${it.name} of ${type.name}, as for an internal " +
                    "function, so that a table cannot name it. Make the function public or leave out the type."
            }
        }

private fun signature(method: Method): String =
    "${method.name}(${method.parameterTypes.joinToString(",") { it.simpleName }})"

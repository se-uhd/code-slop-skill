package de.seuhd.codeslop.models.statechart

/**
 * Returns the names of the actions of the next-state relation of a TLA+ module: the disjuncts of the definition
 * `Next ==` up to the first empty line, such as `AddCoffee` and `Undo` for `Next == AddCoffee \/ Undo`.
 *
 * @param module the source of the TLA+ module
 */
fun nextActions(module: String): Set<String> {
    require("\nNext ==" in module) { "The module has no definition `Next ==` at the start of a line." }
    return module
        .substringAfter("\nNext ==")
        .substringBefore("\n\n")
        .split("\\/")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()
}

/**
 * Returns the names of the functions that [type] declares, without the functions that the compiler adds, such as the
 * bridge of a default argument.
 *
 * @param type an interface or a class of the code
 */
fun functionNames(type: Class<*>): Set<String> =
    type.declaredMethods
        .filterNot { it.isSynthetic }
        .map { it.name }
        .toSet()

/**
 * Returns the functions of [types] that the annotation [annotation] marks, by the name of each action that the
 * annotation gives, such as `CoffeeService.undo` for the actions `Undo` and `RefuseUndo`. The app defines the
 * annotation, so that its code does not depend on this library.
 *
 * @param types the interfaces or classes whose functions take the steps of the model
 * @param annotation the annotation of the app that names the actions of a function
 * @param actions returns the names of the actions of an annotation
 * @return each function as `Type.function`, by the name of its action
 */
fun <A : Annotation> annotatedActions(
    types: Collection<Class<*>>,
    annotation: Class<A>,
    actions: (A) -> Array<out String>
): Map<String, Set<String>> =
    types
        .flatMap { type ->
            type.declaredMethods.flatMap { method ->
                val names = method.getAnnotation(annotation)?.let(actions).orEmpty()
                names.map { it to "${type.simpleName}.${method.name}" }
            }
        }.groupBy({ it.first }, { it.second })
        .mapValues { (_, functions) -> functions.toSortedSet() }

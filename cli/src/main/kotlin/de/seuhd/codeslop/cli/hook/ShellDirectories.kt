package de.seuhd.codeslop.cli.hook

import java.nio.file.Path

/**
 * The working directory of each command of a shell line, from the directory [start] and the commands `cd`, `pushd`,
 * and `popd` before it, with `cd -` for the previous directory. A change in a subshell ends with the subshell. A
 * directory from an expansion, or a form that the class does not model, such as `pushd +1`, is null from there on.
 */
class ShellDirectories(
    start: Path
) {
    private var current: Path? = start
    private var previous: Path? = null
    private val stack = ArrayDeque<Path?>()
    private val outer = ArrayDeque<Path?>()

    internal fun before(command: ShellLine.Command): Path? {
        // ADR-016 a change of the directory in a subshell or in a pipeline ends with it
        while (outer.size < command.depth) outer.addLast(current)
        while (outer.size > command.depth) current = outer.removeLast()
        val directory = current
        if (command.operator == "|" || command.operator == "|&") return directory
        val target = command.arguments.firstOrNull { !it.startsWith("-") || it == "-" }
        when (command.name) {
            "cd" -> {
                move(if (target == "-") previous else resolve(target ?: "~"))
            }

            "pushd" -> {
                stack.addLast(directory)
                move(target?.let(::resolve))
            }

            "popd" -> {
                move(stack.removeLastOrNull())
            }
        }
        return directory
    }

    /** The directory [path] relative to the current directory, or null when it is unknown. */
    fun resolve(path: String): Path? =
        if (ShellLine.MARK in path || STACK.matches(path)) null else current?.let { Posts.resolve(it, path) }

    private fun move(target: Path?) {
        previous = current
        current = target
    }

    private companion object {
        private val STACK = Regex("""[+-][0-9]+""")
    }
}

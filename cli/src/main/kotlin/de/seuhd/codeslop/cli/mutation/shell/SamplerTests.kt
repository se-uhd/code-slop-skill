package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * The test files that run each file of a repository, as the shell sampler picks them. A shell file loads another file
 * when a word of its commands ends with the path of the other file, or with its name with an extension, such as
 * `agent.sh` in `load_mac agent.sh` or `"$REPO_DIR/bin/mac-check"`. A word with a space, such as a message, names no
 * file. A shell file also loads a file by the `load` of bats, and any file loads a module that a jq program in it
 * includes or imports, such as `jq -L lib 'include "mac-report"; ...'`. A test file runs each file that it loads, also
 * through other files.
 */
class SamplerTests(
    files: List<SourceFile>,
    private val test: (String) -> Boolean
) {
    private val paths = files.map { it.path }.toSet()
    private val names: Map<String, List<String>> =
        files
            .flatMap { file ->
                val name = file.path.substringAfterLast('/')
                listOfNotNull(file.path, name.takeIf { '.' in it }).map { it to file.path }
            }.groupBy({ it.first }, { it.second })
    private val loads: Map<String, Set<String>> = files.associate { it.path to loads(it) }

    /** The test files that run [path], in the order of their paths. */
    fun of(path: String): List<String> = paths.filter { test(it) && path in reach(it) }.sorted()

    private fun reach(start: String): Set<String> {
        val seen = mutableSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            loads[queue.removeFirst()].orEmpty().filter(seen::add).forEach(queue::addLast)
        }
        return seen - start
    }

    private fun loads(file: SourceFile): Set<String> {
        val commands = if (file.language.id == SHELL) commands(file) else emptyList()
        val dir = file.path.substringBeforeLast('/', "")
        val named =
            commands
                .flatMap { it.words }
                .map { unquoted(it) }
                .filter { it.none(Char::isWhitespace) }
                .flatMap(::named)
        val loaded =
            commands
                .flatMap { it.words.zipWithNext() }
                .filter { (word, _) -> word == "load" }
                .map { (_, name) -> unquoted(name) }
                .flatMap { listOf(normalize(dir, "$it.bash"), normalize(dir, it)) }
        val modules = (listOf(file) + file.programs).flatMap { program -> INCLUDE.findAll(uncommented(program)) }
        val included =
            modules.map { it.groupValues[1] }.flatMap { module ->
                paths.filter { it.endsWith(".jq") && (it == "$module.jq" || it.endsWith("/$module.jq")) }
            }
        return (named + included + loaded.filter { it in paths }).toSet() - file.path
    }

    private fun commands(file: SourceFile): List<ShellCommands.Command> {
        val commands = ShellCommands(file)
        return (1..commands.lines.size).flatMap { commands.commands(it) } + commands.substitutions(file.text.indices)
    }

    private fun named(word: String): List<String> =
        (listOf(word) + word.indices.filter { word[it] in "/=" }.map { word.substring(it + 1) })
            .flatMap { names[it].orEmpty() }

    private fun unquoted(word: String): String = word.filterNot { it == '"' || it == '\'' }

    private fun normalize(
        dir: String,
        path: String
    ): String {
        val parts = ArrayDeque<String>()
        for (part in "$dir/$path".split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun uncommented(program: SourceFile): String {
        val text = StringBuilder(program.text)
        for (span in program.comments) for (i in span.range) if (text[i] != '\n') text[i] = ' '
        return text.toString()
    }

    private companion object {
        const val SHELL = "shell"
        private val INCLUDE = Regex("""\b(?:include|import)\s+\\?"([^"\\]+)\\?"""")
    }
}

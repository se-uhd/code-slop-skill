package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellExpansions
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage

/**
 * Finds the test files that run each file, for the shell sampler. A shell file loads a file whose path, or name with an
 * extension, ends a word of its commands, such as `"$REPO_DIR/bin/mac-check"`, unless the word has a space outside its
 * expansions. It also loads the files that the test scanner reads for its commands in [ShellLanguage.LOADERS]. Any
 * file loads the jq modules that a jq program in it includes, such as `jq -L lib 'include "report"; .'`. A test file
 * runs each file that it loads, directly or through other files.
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
    private val loads: Map<String, Loads> = files.associate { it.path to loadsOf(it) }
    private val reached = mutableMapOf<String, Set<String>>()

    /** The test files that run [path], sorted by path. */
    fun of(path: String): List<String> =
        paths.filter { test(it) && path in reached.getOrPut(it) { reach(it) } }.sorted()

    private fun reach(start: String): Set<String> {
        val testDirectory = LoadPaths.directory(start)
        val seen = mutableSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            val path = queue.removeFirst()
            loads[path]
                ?.files(testDirectory)
                .orEmpty()
                .filter(seen::add)
                .forEach(queue::addLast)
        }
        return seen - start
    }

    private inner class Loads(
        private val shell: SourceFile?,
        private val commands: List<ShellCommands.Command>,
        private val named: Set<String>
    ) {
        private val byTestDirectory = mutableMapOf<String, Set<String>>()

        fun files(testDirectory: String): Set<String> =
            byTestDirectory.getOrPut(testDirectory) {
                named +
                    loaded(testDirectory)
            }

        private fun loaded(testDirectory: String): List<String> {
            val file = shell ?: return emptyList()
            val patterns = LANGUAGE.loads(file, testDirectory, commands)
            return paths.filter { path -> path != file.path && patterns.any { it.matches(path) } }
        }
    }

    private fun loadsOf(file: SourceFile): Loads {
        val commands = if (file.language.id == SHELL) commands(file) else emptyList()
        val named =
            commands
                .flatMap { it.words }
                .mapNotNull { ShellExpansions.globbed(ShellCommands.unquoted(it)) }
                .filter { it.none(Char::isWhitespace) }
                .flatMap(::named)
        val modules =
            (listOf(file) + file.programs)
                .filter { it.language.id == JQ }
                .flatMap { program -> INCLUDE.findAll(uncommented(program)) }
        val included =
            modules.map { it.groupValues[1] }.flatMap { module ->
                paths.filter { it.endsWith(".jq") && (it == "$module.jq" || it.endsWith("/$module.jq")) }
            }
        return Loads(file.takeIf { it.language.id == SHELL }, commands, (named + included).toSet() - file.path)
    }

    private fun commands(file: SourceFile): List<ShellCommands.Command> = file.shellCommands.all

    private fun named(word: String): List<String> =
        (listOf(word) + word.indices.filter { word[it] in "/=" }.map { word.substring(it + 1) })
            .flatMap { names[it].orEmpty() }

    private fun uncommented(program: SourceFile): String {
        val text = StringBuilder(program.text)
        for (span in program.comments) for (i in span.range) if (text[i] != '\n') text[i] = ' '
        return text.toString()
    }

    private companion object {
        const val SHELL = "shell"
        const val JQ = "jq"
        private val LANGUAGE = ShellLanguage()
        private val INCLUDE = Regex("""\b(?:include|import)\s+\\?"([^"\\]+)\\?"""")
    }
}

package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * POSIX shell, Bash, and bats: `.bats` files and shell scripts named like tests. A function is `name()` or
 * `function name`, and a file loads another with `load` of bats, `source` or `.`, or `bats_load_library`.
 */
class ShellLanguage : LanguageAdapter {
    override val id = "shell"
    override val names = listOf("Bash", "Zsh", "POSIX shell")
    override val extensions = setOf("sh", "bash", "bats")
    override val interpreters = listOf("sh", "bash", "zsh")
    override val testPatterns = listOf(Regex("\\.bats$"), Regex("(^|/)test_[^/]*\\.sh$"), Regex("_test\\.sh$"))
    override val exampleTestPath = "example.bats"
    override val syntax = Syntax.Shell
    override val functions =
        Regex("""^[ \t]*(?:function[ \t]+|(?=$NAME[ \t]*\([ \t]*\)))(?<name>$NAME)""", RegexOption.MULTILINE)

    /**
     * The files of `load`, `source`, `.`, and `bats_load_library`. `load` takes a path relative to the directory of the
     * test, also after `$BATS_TEST_DIRNAME`, and adds `.bash`. The path of `source` or `.` is in any directory, as
     * [LoadPaths.anywhere] decides. A library is in any directory of `BATS_LIB_PATH`.
     */
    override fun loads(file: SourceFile): List<Regex> {
        val commands = ShellCommands(file)
        val directory = LoadPaths.directory(file.path)
        return commands.lines.indices
            .flatMap { commands.commands(it + 1) }
            .mapNotNull { command ->
                command.arguments.firstOrNull()?.filterNot { it == '"' || it == '\'' }?.let { word ->
                    when (command.name) {
                        "load" -> load(directory, word)
                        "source", "." -> anywhere(word, directory)
                        "bats_load_library" -> word.takeIf { PLAIN.matches(it) }?.let(::library)
                        else -> null
                    }
                }
            }
    }

    private fun load(
        directory: String,
        word: String
    ): Regex? =
        TEST_DIRECTORY
            .replace(word, "")
            .takeIf { PLAIN.matches(it) && !it.startsWith("/") }
            ?.let { LoadPaths.resolve(directory, it) }
            ?.let { Regex(Regex.escape(it) + "(?:\\.bash)?") }

    private fun library(name: String): Regex = Regex(LoadPaths.ending(name).pattern + "(?:\\.bash|/load\\.bash|/load)?")

    companion object {
        /**
         * The pattern of the paths that the unquoted shell [word] of a file in [directory] names in any directory, with
         * each expansion as a name, such as `"$ROOT/mac/$1"` ([LoadPaths.anywhere]).
         */
        fun anywhere(
            word: String,
            directory: String = ""
        ): Regex = LoadPaths.anywhere(word.split('/').map { EXPANSION.replace(it, "*") }, directory)

        private const val NAME = """[A-Za-z_][\w:-]*"""
        private val TEST_DIRECTORY = Regex("""^\$\{?BATS_TEST_DIRNAME}?/""")
        private val EXPANSION = Regex("""\$\{[^}]*}|\$\([^)]*\)|\$[A-Za-z_][A-Za-z0-9_]*|\$[0-9@*#?$!-]|`[^`]*`""")
        private val PLAIN = Regex("""[\w./@+-]+""")
    }
}

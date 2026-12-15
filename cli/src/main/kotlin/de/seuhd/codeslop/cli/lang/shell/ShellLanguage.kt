package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.ShellHeads
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The adapter for POSIX shell, Bash, Zsh, and bats. A test is a `.bats` file or a shell script with a test name, such
 * as `test_x.sh` or `x_test.sh`. A function is `name()` or `function name`, and a file loads another with the bats
 * `load`, with `source` or `.`, or with `bats_load_library`.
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
        Regex(
            """^[ \t]*(?:function[ \t]+|(?=${ShellHeads.NAME}${ShellHeads.PARENTHESES}))(?<name>${ShellHeads.NAME})""",
            RegexOption.MULTILINE
        )

    /**
     * The patterns of the files that the [LOADERS] commands in [file] load when a test runs in [testDirectory]. A
     * command counts by its [ShellCommands.Command.name]. [load] resolves the file of `load`, and [sourcePattern] the
     * files of `source` and `.`.
     */
    override fun loads(
        file: SourceFile,
        testDirectory: String
    ): List<Regex> = loads(file, testDirectory, file.shellCommands.logical)

    /** The patterns of the files that the [LOADERS] commands among [commands] load, as in [loads]. */
    fun loads(
        file: SourceFile,
        testDirectory: String,
        commands: List<ShellCommands.Command>
    ): List<Regex> {
        val directory = LoadPaths.directory(file.path)
        return commands.mapNotNull { command ->
            val word = pathIndex(command)?.let(command.words::getOrNull) ?: return@mapNotNull null
            val path = ShellCommands.unquoted(word).takeIf { it.isNotEmpty() }
            when (command.name) {
                "load" -> path?.let { load(it, directory, testDirectory) }
                "bats_load_library" -> path?.takeIf { PLAIN.matches(it) }?.let(::library)
                else -> path?.let { sourcePattern(word, directory, testDirectory) }
            }
        }
    }

    private fun library(name: String): Regex = Regex(LoadPaths.ending(name).pattern + "(?:\\.bash|/load\\.bash|/load)?")

    companion object {
        /** The commands that load the file in their first argument, which [loads] reads. */
        val LOADERS = setOf("load", "source", ".", "bats_load_library")

        private fun pathIndex(command: ShellCommands.Command): Int? {
            if (command.name !in LOADERS) return null
            val first = command.head + 1
            val skips = command.name in setOf("source", ".") && command.words.getOrNull(first) == "--"
            return if (skips) first + 1 else first
        }

        private fun load(
            word: String,
            directory: String,
            testDirectory: String
        ): Regex? {
            val start = ShellStart.of(word)
            val rest = start?.let { word.substring(it.end).trimStart('/') } ?: word
            val folder = start?.folder(testDirectory, directory) ?: testDirectory
            val unknown = start == null && (ShellExpansions.end(word, 0) ?: 0) > 0
            val resolved = LoadPaths.resolve(folder, rest)?.takeIf { it.isNotEmpty() }
            return when {
                rest.startsWith("/") || rest.substringAfterLast('/') in DIRECTORIES -> null
                PLAIN.matches(rest) -> resolved?.let { LoadPaths.exactly(listOf("$it.bash", it)) }
                else -> loadPattern(rest, folder.takeUnless { unknown }, directory)
            }
        }

        private fun loadPattern(
            rest: String,
            folder: String?,
            directory: String
        ): Regex? =
            segments(rest)
                ?.let {
                    if (folder == null) {
                        LoadPaths.anywhere(it, directory)
                    } else {
                        LoadPaths.relative(folder, it)
                    }
                }?.let { Regex(it.pattern + BASH) }

        /**
         * The pattern of the paths that [word], with its quotes, names in a shell file in [directory] for a test in
         * [testDirectory]. The paths are relative to the directory at the start of the word ([ShellStart]), or else in
         * any folder ([LoadPaths.anywhere]). Null when an expansion does not close.
         */
        fun sourcePattern(
            word: String,
            directory: String,
            testDirectory: String
        ): Regex? {
            val path = ShellCommands.unquoted(word)
            val start = ShellStart.of(path)
            val segments = segments(start?.let { path.substring(it.end) } ?: path)
            return when {
                segments == null -> null
                start != null -> LoadPaths.relative(start.folder(testDirectory, directory), segments)
                else -> LoadPaths.anywhere(segments, directory)
            }
        }

        private fun segments(word: String): List<String>? = ShellExpansions.globbed(word)?.split('/')

        private const val BASH = """(?:\.bash)?"""
        private val DIRECTORIES = setOf("", ".", "..")
        private val PLAIN = Regex("""[\w./@+-]+""")
    }
}

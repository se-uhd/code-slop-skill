package de.seuhd.codeslop.cli.lang.shell

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * The adapter for POSIX shell, Bash, Zsh, and bats. A test is a `.bats` file or a shell script with a test name, such
 * as `test_x.sh` or `x_test.sh`. The lexer reads `#` comments at the start of a word, quotes, and heredocs. The
 * functions, the commands, and the files that a file loads with the bats `load`, with `source` or `.`, or with
 * `bats_load_library` come from the syntax tree of shfmt ([ShellTree]).
 */
class ShellLanguage : LanguageAdapter {
    override val id = "shell"
    override val names = listOf("Bash", "Zsh", "POSIX shell")
    override val extensions = setOf("sh", "bash", "bats")
    override val interpreters = listOf("sh", "bash", "zsh")
    override val testPatterns = listOf(Regex("\\.bats$"), Regex("(^|/)test_[^/]*\\.sh$"), Regex("_test\\.sh$"))
    override val exampleTestPath = "example.bats"
    override val alsoRuns = setOf("jq")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings =
                listOf(
                    StringForm("$'", "'", multiLine = true),
                    StringForm("'", escapes = false, multiLine = true),
                    StringForm("\"", multiLine = true, interpolation = "$(" to ")")
                ),
            wordComments = true,
            escapes = true,
            heredocs = true
        )

    /**
     * The patterns of the files that the [LOADERS] commands in [file] load when a test runs in [testDirectory]: [load]
     * resolves the file of `load`, and [sourcePattern] the files of `source` and `.`.
     */
    override fun loads(
        file: SourceFile,
        testDirectory: String
    ): List<Regex> {
        val directory = LoadPaths.directory(file.path)
        return file.shellTree.commands.mapNotNull { command ->
            val word = path(command) ?: return@mapNotNull null
            val value = word.value
            when (command.name) {
                "load" -> load(word, directory, testDirectory)
                "bats_load_library" -> value?.takeIf { PLAIN.matches(it) }?.let(::library)
                else -> sourcePattern(word, directory, testDirectory)
            }
        }
    }

    private fun library(name: String): Regex = Regex(LoadPaths.ending(name).pattern + "(?:\\.bash|/load\\.bash|/load)?")

    companion object {
        /** The commands that load the file in their first argument, which [loads] reads. */
        val LOADERS = setOf("load", "source", ".", "bats_load_library")

        private fun path(command: ShellCommand): ShellWord? {
            if (command.name !in LOADERS) return null
            val skips = command.name in setOf("source", ".") && command.arguments.firstOrNull()?.value == "--"
            return command.arguments.getOrNull(if (skips) 1 else 0)?.takeIf { it.unquoted.isNotEmpty() }
        }

        private fun load(
            word: ShellWord,
            directory: String,
            testDirectory: String
        ): Regex? {
            val start = ShellStart.of(word)
            val rest = if (start != null) word.rest.trimStart('/') else word.glob
            val folder = start?.folder(testDirectory, directory) ?: testDirectory
            val unknown = start == null && word.leading != null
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
        ): Regex? {
            val segments = rest.split('/')
            val pattern =
                if (folder == null) LoadPaths.anywhere(segments, directory) else LoadPaths.relative(folder, segments)
            return pattern?.let { Regex(it.pattern + BASH) }
        }

        /**
         * The pattern of the paths that [word] and [suffix] after it, such as `/report.jq`, name in a file in
         * [directory] for a test in [testDirectory], relative to the start of the word ([ShellStart]) or in any folder.
         * Null for a path out of the root.
         */
        fun sourcePattern(
            word: ShellWord?,
            directory: String,
            testDirectory: String,
            suffix: String = ""
        ): Regex? {
            val start = word?.let(ShellStart::of)
            val base = if (start != null) word.rest else word?.glob.orEmpty()
            val segments = (base + suffix).split('/')
            return if (start != null) {
                LoadPaths.relative(start.folder(testDirectory, directory), segments)
            } else {
                LoadPaths.anywhere(segments, directory)
            }
        }

        private const val BASH = """(?:\.bash)?"""
        private val DIRECTORIES = setOf("", ".", "..")
        private val PLAIN = Regex("""[\w./@+-]+""")
    }
}

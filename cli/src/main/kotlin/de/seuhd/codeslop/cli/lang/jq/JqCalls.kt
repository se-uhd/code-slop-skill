package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.CommentLanguages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellCommand
import de.seuhd.codeslop.cli.lang.shell.ShellWord

/**
 * A call of jq in a shell file with a filter that it reads, such as `jq -e -L lib 'include "report"; ok' out.json`. It
 * holds the [command], the options, the directories of `-L`, and the [program].
 */
class JqCall(
    val command: ShellCommand,
    /** Whether a `!` inverts the status of jq, before the command or after `run`. */
    val inverted: Boolean,
    /** The options without dashes, a group of short options as single letters, such as `e` and `n` of `-en`. */
    val options: Set<String>,
    /** The words after `-L` and `--library-path`, such as `"$ROOT/lib"`. */
    val libraries: List<ShellWord>,
    /** The filter, from the argument of jq. */
    val program: JqProgram
) {
    /** Whether jq exits with 1 when the last output is false or null, with `-e`, so that the call is a check. */
    val checks: Boolean get() = "e" in options || "exit-status" in options
}

/**
 * The calls of jq in a shell file, also after `run` with its options and in command substitutions, from the syntax tree
 * of shfmt. A wrapper before jq, such as `env`, hides the call. The filter is the first argument that is neither an
 * option nor the value of an option, which can also follow it, as jq reads options anywhere before `--`. A filter
 * without an expansion is a jq program at its offset in the shell file. A call with another filter, or with a filter
 * file of `-f`, is left out.
 */
object JqCalls {
    private val VALUES = mapOf("--arg" to 2, "--argjson" to 2, "--slurpfile" to 2, "--rawfile" to 2, "--indent" to 1)
    private val LIBRARY = setOf("-L", "--library-path")
    private val FROM_FILE = setOf("-f", "--from-file")
    private val PLAIN = Regex("""^[^'"$`\\]+$""")
    private val DOUBLE_QUOTED = Regex("""^"[^"$`\\]*"$""")
    private val SINGLE_QUOTED = Regex("""^'[^']*'$""")

    /** The calls of jq in [file]. */
    fun of(file: SourceFile): List<JqCall> = file.shellTree.commands.mapNotNull { of(file, it) }

    private fun of(
        file: SourceFile,
        command: ShellCommand
    ): JqCall? {
        val words = command.words
        var at = 0
        if (words.firstOrNull()?.value == "run") {
            at = 1
            while (words.getOrNull(at)?.value?.let { it == "!" || it.startsWith("-") } == true) at++
        }
        val name = words.getOrNull(at)?.value.orEmpty()
        val reader = Arguments(words.drop(at + 1)).takeIf { name == "jq" || name.endsWith("/jq") }
        val inverted = command.statement.negated || words.take(at).any { it.value == "!" }
        val filter = reader?.filter?.takeIf { !reader.fromFile } ?: return null
        return program(file, filter)?.let { JqCall(command, inverted, reader.options, reader.libraries, it) }
    }

    private fun program(
        file: SourceFile,
        word: ShellWord
    ): JqProgram? {
        val text = file.text.substring(word.start, word.end)
        val quoted = SINGLE_QUOTED.matches(text) || DOUBLE_QUOTED.matches(text)
        if (!quoted && !PLAIN.matches(text)) return null
        val start = if (quoted) word.start + 1 else word.start
        val end = if (quoted) word.end - 1 else word.end
        return JqProgram(SourceFile(file.path, CommentLanguages.JQ, file.text.substring(start, end)), start)
    }

    private class Arguments(
        private val words: List<ShellWord>
    ) {
        val options = mutableSetOf<String>()
        val libraries = mutableListOf<ShellWord>()
        var fromFile = false
            private set
        var filter: ShellWord? = null
            private set
        private var at = 0
        private var operands = false

        init {
            while (at < words.size) {
                read(words[at])
                at++
            }
        }

        private fun read(word: ShellWord) {
            val value = word.value.orEmpty()
            when {
                operands || !value.startsWith("-") || value == "-" -> if (filter == null) filter = word
                value == "--" -> operands = true
                else -> at += option(value, words.getOrNull(at + 1))
            }
        }

        private fun option(
            value: String,
            next: ShellWord?
        ): Int =
            when {
                value in LIBRARY -> {
                    libraries += listOfNotNull(next)
                    1
                }

                value in FROM_FILE -> {
                    fromFile = true
                    1
                }

                value.startsWith("--") -> {
                    options += value.removePrefix("--")
                    VALUES[value] ?: 0
                }

                else -> {
                    options += value.drop(1).map { it.toString() }
                    0
                }
            }
    }
}

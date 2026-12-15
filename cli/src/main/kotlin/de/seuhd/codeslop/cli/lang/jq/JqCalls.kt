package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.ShellHeads
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * A call of jq in a shell file with a filter that it reads, such as `jq -e -L lib 'include "report"; ok' out.json`. It
 * holds the [command], the options, the directories of `-L`, and the [program].
 */
class JqCall(
    val command: ShellCommands.Command,
    /** Whether a `!` before jq inverts its status, also after `run`, unlike [ShellCommands.Command.negated]. */
    val inverted: Boolean,
    /** The options without dashes, a group of short options as single letters, such as `e` and `n` of `-en`. */
    val options: Set<String>,
    /** The words after `-L` and `--library-path` as the shell file spells them, such as `"$ROOT/lib"`. */
    val libraries: List<String>,
    /** The filter, from the argument of jq. */
    val program: JqProgram
) {
    /** Whether jq exits with 1 when the last output is false or null, with `-e`, so that the call is a check. */
    val checks: Boolean get() = "e" in options || "exit-status" in options
}

/**
 * The calls of jq in a shell file, also in command substitutions and over several lines. The filter is the first
 * argument that is neither an option nor the value of an option. Options can also follow it, as jq reads them anywhere
 * before `--`. Only a word in single quotes, in double quotes without an expansion, or without quotes is a filter that
 * jq reads as it stands. A call with any other filter, or with a filter file of `-f`, is left out.
 */
object JqCalls {
    private val VALUES = mapOf("--arg" to 2, "--argjson" to 2, "--slurpfile" to 2, "--rawfile" to 2, "--indent" to 1)
    private val LIBRARY = setOf("-L", "--library-path")
    private val FROM_FILE = setOf("-f", "--from-file")
    private val BATS = setOf("run", "!")
    private val PLAIN = Regex("""^[^'"$`\\]+$""")
    private val DOUBLE_QUOTED = Regex("""^"[^"$`\\]*"$""")
    private val SINGLE_QUOTED = Regex("""^'[^']*'$""")

    /** The calls of jq in [file]. */
    fun of(file: SourceFile): List<JqCall> = file.shellCommands.all.mapNotNull { of(file, it) }

    /**
     * The jq call that [command] of [file] makes, also after `run`, `!`, an assignment, or a wrapper of
     * [ShellHeads.unwrapped], or null if it makes none.
     */
    fun of(
        file: SourceFile,
        command: ShellCommands.Command
    ): JqCall? {
        val words = command.words
        val rest = ShellHeads.unwrapped(command.running, BATS)
        val prefix = if (rest.isEmpty()) -1 else words.size - rest.size
        val jq = prefix >= 0 && words[prefix].substringAfterLast('/') == "jq"
        val reader = if (jq) Arguments(words, prefix + 1) else return null
        val filter = reader.filter?.takeIf { !reader.fromFile }
        val program = filter?.let { program(file, words[it], command.spans[it]) }
        return program?.let { JqCall(command, "!" in words.take(prefix), reader.options, reader.libraries, it) }
    }

    private fun program(
        file: SourceFile,
        word: String,
        span: IntRange
    ): JqProgram? {
        val quoted = SINGLE_QUOTED.matches(word) || DOUBLE_QUOTED.matches(word)
        val start = if (quoted) span.first + 1 else span.first
        val end = if (quoted) span.last else span.last + 1
        val readable = quoted || PLAIN.matches(word)
        return if (readable) {
            JqProgram(
                SourceFile(file.path, JqLanguage(), file.text.substring(start, end)),
                start
            )
        } else {
            null
        }
    }

    private class Arguments(
        private val words: List<String>,
        first: Int
    ) {
        val options = mutableSetOf<String>()
        val libraries = mutableListOf<String>()
        var fromFile = false
            private set
        var filter: Int? = null
            private set
        private val indexes = ShellCommands.operands(words, first)
        private var at = 0
        private var operands = false

        init {
            while (at < indexes.size) {
                read(indexes[at])
                at++
            }
        }

        private fun read(index: Int) {
            val word = words[index]
            when {
                operands || !word.startsWith("-") || word == "-" -> {
                    if (filter == null) filter = index
                }

                word == "--" -> {
                    operands = true
                }

                else -> {
                    at += option(word, indexes.getOrNull(at + 1)?.let(words::get))
                }
            }
        }

        private fun option(
            word: String,
            next: String?
        ): Int =
            when {
                word in LIBRARY -> {
                    libraries += listOfNotNull(next)
                    1
                }

                word.startsWith("-L") -> {
                    libraries += word.removePrefix("-L")
                    0
                }

                word in FROM_FILE -> {
                    fromFile = true
                    1
                }

                word.startsWith("--") -> {
                    options += word.removePrefix("--")
                    VALUES[word] ?: 0
                }

                else -> {
                    options += word.drop(1).map { it.toString() }
                    0
                }
            }
    }
}

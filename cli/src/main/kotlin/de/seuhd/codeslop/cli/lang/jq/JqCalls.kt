package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * A call of jq in a shell file with a filter that it reads, such as `jq -e -L lib 'include "report"; ok' out.json`. It
 * holds the [command], whether a `!` before it turns its status over, the options, the directories of `-L`, and the
 * [program].
 */
class JqCall(
    val command: ShellCommands.Command,
    val negated: Boolean,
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
 * argument that is no option and no value of an option. Options can also follow it, as jq reads them anywhere before
 * `--`. Only a word in single quotes, in double quotes without an expansion, or without quotes is a filter that jq
 * reads as it stands. A call with another filter, or with a filter of `-f`, is none.
 */
object JqCalls {
    private val VALUES = mapOf("--arg" to 2, "--argjson" to 2, "--slurpfile" to 2, "--rawfile" to 2, "--indent" to 1)
    private val LIBRARY = setOf("-L", "--library-path")
    private val FROM_FILE = setOf("-f", "--from-file")
    private val PREFIXES =
        setOf("!", "run", "command", "exec", "time", "nohup", "if", "elif", "while", "until", "then", "do", "else", "{")
    private val ASSIGNMENT = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
    private val REDIRECTION = Regex("""^[0-9&]*(?:<<<|<<|<>|<|>>|>\||>)&?(.*)$""")
    private val PLAIN = Regex("""^[^'"$`\\]+$""")
    private val DOUBLE_QUOTED = Regex("""^"[^"$`\\]*"$""")
    private val SINGLE_QUOTED = Regex("""^'[^']*'$""")

    /** The calls of jq in [file]. */
    fun of(file: SourceFile): List<JqCall> = ShellCommands(file).all.mapNotNull { of(file, it) }

    /** The call of jq that [command] of [file] is, also after `run`, `!`, or an assignment, or null for none. */
    fun of(
        file: SourceFile,
        command: ShellCommands.Command
    ): JqCall? {
        val words = command.words
        val prefix = words.indexOfFirst { it !in PREFIXES && !ASSIGNMENT.matches(it) && !it.startsWith("-") }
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
        private var index = first
        private var operands = false

        init {
            while (index < words.size) {
                read(words[index])
                index++
            }
        }

        private fun read(word: String) {
            val redirection = REDIRECTION.matchEntire(word)
            when {
                redirection != null -> {
                    if (redirection.groupValues[1].isEmpty()) index++
                }

                operands || !word.startsWith("-") || word == "-" -> {
                    if (filter == null) filter = index
                }

                word == "--" -> {
                    operands = true
                }

                else -> {
                    index += option(word, words.getOrNull(index + 1))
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

package de.seuhd.codeslop.cli.lang.jq

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile

/**
 * A call of jq in a shell file, such as `jq -e -L lib 'include "report"; ok' out.json`: its [command], whether a `!`
 * before it turns its status over, its options, the directories of `-L`, and its filter as a [program].
 */
class JqCall(
    val command: ShellCommands.Command,
    val negated: Boolean,
    /** The options without dashes, a group of short options as single letters, such as `e` and `n` of `-en`. */
    val options: Set<String>,
    /** The words after `-L` and `--library-path` as the shell file spells them, such as `"$ROOT/lib"`. */
    val libraries: List<String>,
    /** The filter, or null when it comes from a file of `-f` or is a word with an expansion or several quotes. */
    val program: JqProgram?
) {
    /** Whether jq exits with 1 when the last output is false or null, with `-e`, so that the call is a check. */
    val checks: Boolean get() = "e" in options || "exit-status" in options
}

/**
 * The calls of jq in a shell file, also in command substitutions and over several lines. The filter is the first
 * argument that is no option and no value of an option. Options can also follow it, as jq reads them anywhere before
 * `--`. A word in single quotes, in double quotes without an expansion, or without quotes is a filter that jq reads as
 * it stands.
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

    /** The call of jq that [command] of [file] is, also after `run`, `!`, or an assignment, or null. */
    fun of(
        file: SourceFile,
        command: ShellCommands.Command
    ): JqCall? {
        val words = command.words
        val prefix = words.indexOfFirst { it !in PREFIXES && !ASSIGNMENT.matches(it) && !it.startsWith("-") }
        if (prefix < 0 || words[prefix].substringAfterLast('/') != "jq") return null
        val reader = Arguments(words, prefix + 1)
        val program =
            reader.filter?.takeIf { !reader.fromFile }?.let { index ->
                program(file, words[index], command.spans[index])
            }
        return JqCall(command, "!" in words.take(prefix), reader.options, reader.libraries, program)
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
        words: List<String>,
        first: Int
    ) {
        val options = mutableSetOf<String>()
        val libraries = mutableListOf<String>()
        var fromFile = false
            private set
        var filter: Int? = null
            private set

        init {
            var index = first
            var operands = false
            while (index < words.size) {
                val word = words[index]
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
                index++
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

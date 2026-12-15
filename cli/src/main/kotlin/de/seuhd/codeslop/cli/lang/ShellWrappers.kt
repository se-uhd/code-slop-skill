package de.seuhd.codeslop.cli.lang

/**
 * The single table of wrappers, the commands that run another command given in their operands, such as `env` and
 * `nohup`, with the syntax of their options. [ShellHeads.unwrapped] finds the command that a wrapper runs, and the push
 * guard also reads each option through [Wrapper.option].
 */
object ShellWrappers {
    /**
     * A wrapper [name] and its options. [flags] holds the short flags that still run the command, as `command -p`,
     * [clears] those that also clear the environment, as `env -i`, and [queries] those that run none. [long] names the
     * long flags, [valued] the options with a value in the same word or the next (after `=` for a long option), and
     * [strings] those that run their value. [environment] and [directories] list which [long] and [valued] options
     * change the environment or the directory. [status] is false when a test or a hook in bash or sh does not get the
     * exit status of the command: `coproc` runs it in the background, and neither shell has `noglob`.
     */
    class Wrapper(
        val name: String,
        private val flags: String = "",
        private val long: Set<String> = emptySet(),
        private val valued: Set<String> = emptySet(),
        /** The number of operands before the command, such as 1 for the duration of `timeout`. */
        val operands: Int = 0,
        private val queries: String = "",
        private val strings: Set<String> = emptySet(),
        private val environment: Set<String> = emptySet(),
        private val clears: String = "",
        private val directories: Set<String> = emptySet(),
        val status: Boolean = true
    ) {
        /**
         * The part of [words], the words after the wrapper name, that starts at the command that the wrapper runs. Null
         * when an option does not run a command, such as `command -v` or `env --version`, or when the table lacks an
         * option.
         */
        fun command(words: List<String>): List<String>? =
            options(words).takeIf { it.complete }?.let { words.drop(it.end + operands) }

        /**
         * Reads the options at the start of [words] with their indexes, and the index of the first word after them and
         * after a `--`. [unknown] returns an option that the table lacks, or null to end the options there. An option
         * that runs a string or a query also ends them.
         */
        fun options(
            words: List<String>,
            unknown: (String) -> Option? = { null }
        ): Reading {
            val read = mutableListOf<IndexedValue<Option>>()
            var index = 0
            var complete = true
            while (complete && startsOption(words.getOrNull(index))) {
                val option = option(words[index]) ?: unknown(words[index])
                option?.let { read += IndexedValue(index, it) }
                complete = option != null && option.kind != Kind.STRING && option.kind != Kind.QUERY
                if (option != null && complete) index += option.words
            }
            return Reading(read, index + (if (complete && words.getOrNull(index) == "--") 1 else 0), complete)
        }

        /**
         * What the option [word] does, also in a group of short options such as `-vS` or with its value attached, such
         * as `-S'x'`. A unique prefix of a long option also matches, such as `--ch=x`, as in getopt_long. Null when the
         * table lacks the option or the wrapper does not take `-`.
         */
        fun option(word: String): Option? {
            val name = if (word.startsWith("--")) longName(word.substringBefore('=')) else word
            val attached = '=' in word
            val words = if (attached) 1 else 2
            return when {
                word == "-" -> {
                    Option(word, 1, Kind.FLAG, environment = true).takeIf { clears.isNotEmpty() }
                }

                !word.startsWith("--") -> {
                    short(word.drop(1))
                }

                name in strings -> {
                    Option(name, words, Kind.STRING)
                }

                name in long && !attached -> {
                    Option(name, 1, Kind.FLAG, environment = name in environment)
                }

                name in valued -> {
                    Option(name, words, kind(name), environment = name in environment)
                }

                else -> {
                    null
                }
            }
        }

        private fun startsOption(word: String?): Boolean = word != null && word.startsWith("-") && word != "--"

        private fun longName(prefix: String): String {
            val names =
                buildSet {
                    addAll(strings)
                    addAll(long)
                    addAll(valued)
                }.filter { it.startsWith("--") }
            val unique = names.singleOrNull { it.startsWith(prefix) }.takeIf { prefix.length > 2 }
            return if (prefix in names) prefix else unique ?: prefix
        }

        private fun short(letters: String): Option? {
            val at = letters.indexOfFirst { it !in clears && it !in flags }.takeIf { it >= 0 } ?: letters.length
            val cleared = letters.take(at).any { it in clears }
            val name = "-${letters.getOrNull(at)}"
            val words = if (at == letters.lastIndex) 2 else 1
            return when {
                at == letters.length -> Option("-$letters", 1, Kind.FLAG, environment = cleared)
                letters[at] in queries -> Option(name, 1, Kind.QUERY)
                name in strings -> Option(name, words, Kind.STRING)
                name in valued -> Option(name, words, kind(name), cleared || name in environment)
                else -> null
            }
        }

        /** The value of [option] at [index] in [words], such as `dir` in `-C dir`, `-Cdir`, or `--chdir=dir`. */
        fun value(
            words: List<String>,
            index: Int,
            option: Option
        ): String? {
            val word = words.getOrNull(index)
            return when {
                word == null -> null
                option.words == 2 -> words.getOrNull(index + 1)
                word.startsWith("--") -> word.substringAfter('=')
                else -> word.drop(1).substringAfter(option.name.drop(1))
            }
        }

        private fun kind(name: String): Kind = if (name in directories) Kind.DIRECTORY else Kind.VALUE
    }

    /**
     * The [options] of a wrapper with their indexes in its words, and [end], the index of the first word after them.
     * [complete] is false when an option ends them before the command, such as a query, a string, or an option that
     * the table lacks.
     */
    class Reading(
        val options: List<IndexedValue<Option>>,
        val end: Int,
        val complete: Boolean
    )

    /**
     * What a wrapper option does. A [FLAG] or a [VALUE] keeps the command and its directory. A [DIRECTORY] runs
     * the command in another directory, a [STRING] runs its value as a command line, and a [QUERY] does not run a
     * command.
     */
    enum class Kind { FLAG, VALUE, DIRECTORY, STRING, QUERY }

    /**
     * A wrapper option [name], a letter or a word such as `-S` in `-vS`, and its [kind]. [words] is the number of words
     * that it takes with its value. [environment] is true when it changes the environment of the command, as `env -u`
     * and `env -i` do.
     */
    class Option(
        val name: String,
        val words: Int,
        val kind: Kind,
        val environment: Boolean = false
    )

    /** The wrapper that [word] names, also by a path such as `/usr/bin/env`. */
    fun of(word: String): Wrapper? = ALL[word.substringAfterLast('/')]

    /** The wrappers by name. */
    val ALL: Map<String, Wrapper> =
        listOf(
            Wrapper("time", flags = "p", valued = setOf("-o", "-f")),
            Wrapper("builtin"),
            Wrapper("nohup"),
            Wrapper("coproc", status = false),
            Wrapper("noglob", status = false),
            Wrapper("command", flags = "p", queries = "vV"),
            Wrapper("exec", flags = "l", valued = setOf("-a"), clears = "c"),
            Wrapper("nice", valued = setOf("-n", "--adjustment")),
            Wrapper("stdbuf", valued = setOf("-i", "-o", "-e", "--input", "--output", "--error")),
            Wrapper(
                "timeout",
                flags = "v",
                long = setOf("--foreground", "--preserve-status", "--verbose"),
                valued = setOf("-s", "-k", "--signal", "--kill-after"),
                operands = 1
            ),
            Wrapper(
                "flock",
                flags = "sexnoFu",
                long =
                    setOf("--shared", "--exclusive", "--unlock", "--nonblocking", "--nb", "--close", "--no-fork") +
                        setOf("--verbose"),
                valued = setOf("-w", "--wait", "--timeout", "-E", "--conflict-exit-code"),
                operands = 1,
                queries = "hV"
            ),
            Wrapper(
                "env",
                flags = "v0",
                long = setOf("--ignore-environment", "--debug", "--null"),
                valued = setOf("-u", "--unset", "-C", "--chdir", "-P", "-a", "--argv0"),
                strings = setOf("-S", "--split-string"),
                environment = setOf("-u", "--unset", "--ignore-environment"),
                clears = "i",
                directories = setOf("-C", "--chdir")
            )
        ).associateBy { it.name }
}

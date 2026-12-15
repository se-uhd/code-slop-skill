package de.seuhd.codeslop.cli.lang

/**
 * Reads the options that `sh`, `bash`, `dash`, `ksh`, and `zsh` take before the script, as the shells do. `-c`, `-s`,
 * and `-n` also count inside a group of short options. `-o`, `-O`, `+o`, `+O`, `--rcfile`, and `--init-file` take their
 * value from the next word, also at the end of a group such as `-xo errexit`. `--` or `-` ends the options.
 */
object ShellOptions {
    /** The shells whose options [read] parses. */
    val SHELLS = setOf("sh", "bash", "dash", "ksh", "zsh")

    /**
     * The result of [read]: the index of the first word after the options, whether `-c` runs a string, and whether
     * `-s` runs the standard input. [runs] is false when `-n` or `-o noexec` keeps the shell from running commands.
     */
    data class Reading(
        val operand: Int,
        val string: Boolean,
        val input: Boolean,
        val runs: Boolean = true
    )

    /** Reads the options in [words], the words after the shell name. */
    fun read(words: List<String>): Reading {
        var index = 0
        var string = false
        var input = false
        var runs = true
        while (index < words.size && option(words[index])) {
            val word = words[index]
            val valued = VALUED.matches(word)
            if (STRING.matches(word)) string = true
            if (INPUT.matches(word)) input = true
            val option = valued && word.startsWith("-") && words.getOrNull(index + 1) == NOEXEC
            if (NO_EXEC.matches(word) || option) runs = false
            index += if (valued) 2 else 1
        }
        if (words.getOrNull(index) in ENDS) index++
        return Reading(index, string, input, runs)
    }

    /** The file that `source` or `.` runs: the first of [words], the words after the command, or the one after `--`. */
    fun sourced(words: List<String>): String? = words.getOrNull(if (words.firstOrNull() == "--") 1 else 0)

    private fun option(word: String): Boolean = word.length > 1 && word[0] in "-+" && word != "--"

    private val STRING = Regex("""-[^-]*c.*""")
    private val INPUT = Regex("""-[^-]*s.*""")
    private val VALUED = Regex("""[-+][^-]*[oO].*|--rcfile|--init-file""")
    private val NO_EXEC = Regex("""-[^-]*n.*""")
    private const val NOEXEC = "noexec"
    private val ENDS = setOf("--", "-")
}

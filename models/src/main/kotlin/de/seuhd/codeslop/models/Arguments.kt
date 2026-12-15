package de.seuhd.codeslop.models

/**
 * The command-line arguments of a library command: the mode, the positional arguments after it, and the options in the
 * form `--name=value`.
 *
 * @property mode `write` or `check`
 * @property positional the arguments after the mode that do not start with `--`
 * @property options the value of each option, by its name without `--`
 */
class Arguments(
    val mode: String,
    val positional: List<String>,
    private val options: Map<String, String>
) {
    /**
     * Returns the value of the option [name], or [default] when the arguments do not set it.
     *
     * @param name the name of the option without `--`
     * @param default the value when the option is missing
     */
    fun option(
        name: String,
        default: String
    ): String = options[name] ?: default

    /**
     * Returns the instruction after a message about a diagram that differs: run the command of `--write-command`, the
     * Gradle task of `--write-task`, or, without either option, the same command in the mode `write`.
     */
    fun writeInstruction(): String =
        options[WRITE_COMMAND]?.let { "Run `$it` and commit it." }
            ?: options[WRITE_TASK]?.let { "Run `gradle $it` and commit it." }
            ?: "Run the same command with the mode write instead of check, and commit it."

    companion object {
        /** The modes of each command: `write` writes the diagrams, and `check` fails when one differs. */
        val MODES = setOf("write", "check")

        /** The option for the command that writes the diagrams, such as `mvn -q exec:java@diagrams`. */
        const val WRITE_COMMAND = "write-command"

        /** The option for the Gradle task that writes the diagrams, such as `:models:statecharts`. */
        const val WRITE_TASK = "write-task"

        /**
         * Parses [args] and fails with [usage] when the mode is unknown, when the number of positional arguments is
         * not [positional], or when an option is not one of [known].
         *
         * @param args the arguments of `main`
         * @param positional the number of positional arguments after the mode
         * @param known the names of the options that the command accepts
         * @param usage the usage line of the command
         */
        fun parse(
            args: Array<String>,
            positional: Int,
            known: Set<String>,
            usage: String
        ): Arguments {
            val (flags, values) = args.drop(1).partition { it.startsWith("--") }
            val options =
                flags.associate { flag ->
                    val name = flag.removePrefix("--").substringBefore("=")
                    require(name in known && "=" in flag) { "Unknown option $flag. Usage: $usage" }
                    name to flag.substringAfter("=")
                }
            require(args.firstOrNull() in MODES && values.size == positional) { "Usage: $usage" }
            return Arguments(args[0], values, options)
        }
    }
}

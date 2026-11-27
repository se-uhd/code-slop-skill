package de.seuhd.codeslop.models

/**
 * The arguments of a command of the library: the mode, the positional arguments after it, and the options of the form
 * `--name=value`.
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
     * @param default the value without the option
     */
    fun option(
        name: String,
        default: String
    ): String = options[name] ?: default

    companion object {
        /** The modes of each command: `write` writes the diagrams, and `check` fails when one differs. */
        val MODES = setOf("write", "check")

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

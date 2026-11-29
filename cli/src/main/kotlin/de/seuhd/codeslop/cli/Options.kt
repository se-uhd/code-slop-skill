package de.seuhd.codeslop.cli

/** An error in the arguments of a subcommand. */
class UsageException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

/** The options and positional arguments of a subcommand. */
class Options(
    private val values: Map<String, String>,
    private val flags: Set<String>,
    val positional: List<String>
) {
    fun value(name: String): String? = values[name]

    fun flag(name: String): Boolean = name in flags

    companion object {
        /** The flag after which a command prints its usage instead of running. */
        const val HELP = "--help"

        /** Whether [args] ask for the usage with [HELP] before a `--`, whatever the command reads. */
        fun help(args: List<String>): Boolean = HELP in args.takeWhile { it != "--" }

        /** Parses [args], where the options in [valued] take a value and the flags are [known], or any when empty. */
        fun parse(
            args: List<String>,
            valued: Set<String> = emptySet(),
            known: Set<String> = emptySet()
        ): Options {
            val values = linkedMapOf<String, String>()
            val flags = linkedSetOf<String>()
            val positional = mutableListOf<String>()
            var i = 0
            var onlyPositional = false
            while (i < args.size) {
                val arg = args[i]
                when {
                    onlyPositional || !arg.startsWith("--") -> {
                        positional += arg
                    }

                    arg == "--" -> {
                        onlyPositional = true
                    }

                    arg.contains('=') && arg.substringBefore('=') in valued -> {
                        values[arg.substringBefore('=')] = arg.substringAfter('=')
                    }

                    arg in valued -> {
                        values[arg] = args.getOrNull(++i) ?: throw UsageException("$arg needs a value")
                    }

                    known.isEmpty() || arg in known -> {
                        flags += arg
                    }

                    else -> {
                        throw UsageException("unknown option $arg")
                    }
                }
                i++
            }
            return Options(values, flags, positional)
        }
    }
}

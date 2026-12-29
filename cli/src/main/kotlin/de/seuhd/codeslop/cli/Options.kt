package de.seuhd.codeslop.cli

/** An error in the arguments of a command, with the [kind] of its row, such as `unknown-option`. */
class UsageException(
    override val message: String,
    cause: Throwable? = null,
    val kind: String = USAGE_ERROR
) : IllegalArgumentException(message, cause) {
    private companion object {
        const val USAGE_ERROR = "usage-error"
    }
}

/** The options and positional arguments of a subcommand. */
class Options(
    private val values: Map<String, List<String>>,
    private val flags: Set<String>,
    val positional: List<String>
) {
    /** The value of the option [name], the last one when it is given several times, or null without it. */
    fun value(name: String): String? = values(name).lastOrNull()

    /** Each value of the option [name], in the order of the arguments. */
    fun values(name: String): List<String> = values[name].orEmpty()

    fun flag(name: String): Boolean = name in flags

    /** These options of the [command] that takes no argument. A usage error names the first argument that is left. */
    fun withoutArguments(command: String): Options {
        val stray = positional.firstOrNull() ?: return this
        throw UsageException("$command takes no argument, but got $stray")
    }

    companion object {
        /** The flag after which a command prints its usage instead of running. */
        const val HELP = "--help"

        /** Whether [args] contain [HELP] before a `--`, whichever options the command takes. */
        fun help(args: List<String>): Boolean = HELP in args.takeWhile { it != "--" }

        /** Parses [args]. The options in [valued] take a value, [known] lists the flags, and any other flag fails. */
        fun parse(
            args: List<String>,
            valued: Set<String> = emptySet(),
            known: Set<String> = emptySet()
        ): Options {
            val values = linkedMapOf<String, MutableList<String>>()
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
                        values.getOrPut(arg.substringBefore('=')) { mutableListOf() } += arg.substringAfter('=')
                    }

                    arg in valued -> {
                        values.getOrPut(arg) { mutableListOf() } +=
                            args.getOrNull(++i)
                                ?: throw UsageException("$arg needs a value", kind = "missing-option-value")
                    }

                    arg in known -> {
                        flags += arg
                    }

                    else -> {
                        throw UsageException("unknown option $arg", kind = "unknown-option")
                    }
                }
                i++
            }
            return Options(values, flags, positional)
        }
    }
}

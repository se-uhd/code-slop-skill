package de.seuhd.codeslop.cli.hook

internal class Flags(
    private val wanted: Map<String, String>,
    private val valued: String = "",
    private val valuedLong: Set<String> = emptySet()
) {
    /** The wanted options of a command line as pairs of the key and the value, and the words that are no options. */
    data class Parsed(
        val options: List<Pair<String, String>>,
        val positional: List<String>
    )

    /**
     * The options of [args] as pflag, the parser of gh and glab, reads them. In a group of short options such as
     * `-db value`, each letter before the first one that takes a value is a switch.
     */
    fun parse(args: List<String>): Parsed {
        val options = mutableListOf<Pair<String, String>>()
        val positional = mutableListOf<String>()
        var index = 0
        while (index < args.size && args[index] != "--") {
            val arg = args[index]
            val next = args.getOrNull(index + 1)
            val (taken, option) =
                when {
                    arg.startsWith("--") -> long(arg, next)
                    arg.startsWith("-") && arg.length > 1 -> short(arg.drop(1), next)
                    else -> 1 to null
                }
            if (!arg.startsWith("-") || arg == "-") positional += arg
            option?.let { options += it }
            index += taken
        }
        positional += args.drop(index + 1)
        return Parsed(options, positional)
    }

    private fun long(
        arg: String,
        next: String?
    ): Pair<Int, Pair<String, String>?> {
        val name = arg.substringBefore('=')
        val key = wanted[name]
        return when {
            '=' in arg -> 1 to key?.let { it to arg.substringAfter('=') }
            key == null -> (if (name in valuedLong && next != null) 2 else 1) to null
            next == null -> 1 to null
            else -> 2 to (key to next)
        }
    }

    private fun short(
        group: String,
        next: String?
    ): Pair<Int, Pair<String, String>?> {
        val index = group.indexOfFirst { "-$it" in wanted || it in valued }
        if (index < 0) return 1 to null
        val rest = group.substring(index + 1).removePrefix("=")
        val value = rest.ifEmpty { next }
        val taken = if (rest.isEmpty() && next != null) 2 else 1
        return taken to wanted["-${group[index]}"]?.let { key -> value?.let { key to it } }
    }
}

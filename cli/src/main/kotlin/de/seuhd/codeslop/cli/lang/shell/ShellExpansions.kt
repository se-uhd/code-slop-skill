package de.seuhd.codeslop.cli.lang.shell

/**
 * Finds the expansions in a shell word: `$NAME`, a special parameter, `${...}`, `$(...)`, and a command substitution in
 * backquotes.
 */
object ShellExpansions {
    /** The offset after the expansion at [from] in [word], [from] for none, or null for one that does not close. */
    fun end(
        word: String,
        from: Int
    ): Int? {
        val open = word.getOrNull(from + 1)
        return when {
            word.startsWith("$(", from) || word.startsWith($$"${", from) -> {
                val close = if (open == '(') ')' else '}'
                var depth = 0
                var index = from + 1
                var end: Int? = null
                while (end == null && index < word.length) {
                    when (word[index]) {
                        open -> depth++
                        close -> if (--depth == 0) end = index + 1
                    }
                    index++
                }
                end
            }

            word.getOrNull(from) == '`' -> {
                word.indexOf('`', from + 1).takeIf { it >= 0 }?.plus(1)
            }

            else -> {
                SIMPLE.matchAt(word, from)?.let { from + it.value.length } ?: from
            }
        }
    }

    /**
     * [word] as a glob, with one `*` for each run of adjacent expansions, such as `*.sh` for `$A$B.sh`. The offsets
     * therefore differ from those in [word]. Null when an expansion does not close.
     */
    fun globbed(word: String): String? {
        val out = StringBuilder()
        var index = 0
        while (index < word.length) {
            val end = end(word, index) ?: return null
            if (end > index) {
                if (out.lastOrNull() != '*') out.append('*')
                index = end
            } else {
                out.append(word[index++])
            }
        }
        return out.toString()
    }

    private val SIMPLE = Regex("""\$[A-Za-z_][A-Za-z0-9_]*|\$[0-9@*#?$!-]""")
}

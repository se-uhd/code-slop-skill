package de.seuhd.codeslop.cli.hook

// ADR-016 the patterns of the shell and of find: the translation of a glob into a regular expression, for FolderWords,
// FolderFinds, and ShellDirectories. The guard reads a brace list as written and does not expand it
internal object ShellPatterns {
    /** The characters that start a glob: `*`, `?`, and the `[` of a bracket expression. */
    const val GLOB = "*?["

    /**
     * The regular expression of the glob [pattern], as the shell and find match a name: `*`, `?`, a bracket expression,
     * also negated with `!` or `^`, and a backslash escape. A bracket expression with a class such as `[:digit:]`
     * matches any one character.
     */
    fun glob(pattern: String): Regex {
        val regex = StringBuilder()
        var index = 0
        while (index < pattern.length) {
            val c = pattern[index]
            val end = if (c == '[') closing(pattern, index) else -1
            when {
                c == '\\' && index + 1 < pattern.length -> regex.append(Regex.escape(pattern[++index].toString()))
                c == '*' -> regex.append("[^/]*")
                c == '?' -> regex.append(ONE)
                end > 0 -> regex.append(bracket(pattern.substring(index + 1, end))).also { index = end }
                else -> regex.append(Regex.escape(c.toString()))
            }
            index++
        }
        return runCatching { Regex(regex.toString()) }.getOrDefault(ANY)
    }

    // ADR-016 the index of the ] that closes the bracket expression at open, or -1. A ] right after [, [!, or [^ is a
    // member, and so is a class such as [:digit:]
    private fun closing(
        pattern: String,
        open: Int
    ): Int {
        var index = open + 1
        if (pattern.getOrNull(index) == '!' || pattern.getOrNull(index) == '^') index++
        if (pattern.getOrNull(index) == ']') index++
        while (index < pattern.length && pattern[index] != ']') {
            index = CLASS
                .matchAt(pattern, index)
                ?.range
                ?.last
                ?.plus(1) ?: (index + 1)
        }
        return if (index < pattern.length) index else -1
    }

    private fun bracket(body: String): String {
        val negated = body.startsWith("!") || body.startsWith("^")
        val members = if (negated) body.drop(1) else body
        val escaped =
            members
                .replace("\\", "\\\\")
                .replace("[", "\\[")
                .replace("]", "\\]")
                .replace("&", "\\&")
        return when {
            CLASS.containsMatchIn(members) -> ONE
            negated -> "[^/$escaped]"
            else -> "[$escaped]"
        }
    }

    private const val ONE = "[^/]"
    private val ANY = Regex(".*")
    private val CLASS = Regex("""\[([:=.]).+?\1]""")
}

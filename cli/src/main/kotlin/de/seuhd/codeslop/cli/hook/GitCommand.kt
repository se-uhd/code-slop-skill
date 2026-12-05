package de.seuhd.codeslop.cli.hook

/**
 * A command of git as git(1) reads its words: the [directories] of `-C`, the other [globals] before the subcommand, the
 * [subcommand], and its [arguments]. The guard of a push reads it (ADR 016).
 */
data class GitCommand(
    val directories: List<String>,
    val globals: List<String>,
    val subcommand: String?,
    val arguments: List<String>
) {
    /** The options of a push before its first positional word, or before `--`. */
    val options: List<String>
        get() = split().first

    /** The remote of a push, from `--repo` or the first positional word, or null for the default remote. */
    val remote: String?
        get() = split().second.firstOrNull() ?: options.lastOrNull { it.startsWith("--repo=") }?.substringAfter('=')

    /** The refspecs of a push after its remote. */
    val refspecs: List<String>
        get() = split().second.drop(1)

    private fun split(): Pair<List<String>, List<String>> {
        val options = mutableListOf<String>()
        val positional = mutableListOf<String>()
        var index = 0
        var ended = false
        while (index < arguments.size) {
            val word = arguments[index]
            when {
                ended || !word.startsWith("-") || word == "-" -> positional += word
                word == "--" -> ended = true
                word in PUSH_VALUED -> options += listOfNotNull(word, arguments.getOrNull(++index)).joinToString(" ")
                else -> options += word
            }
            index++
        }
        return options to positional
    }

    companion object {
        /** The command of git in [words], or null when the words do not run git. */
        fun of(words: List<String>): GitCommand? {
            if (words.firstOrNull()?.substringAfterLast('/') != "git") return null
            val directories = mutableListOf<String>()
            val globals = mutableListOf<String>()
            var index = 1
            while (index < words.size && words[index].startsWith("-")) {
                val word = words[index]
                val value = words.getOrNull(index + 1)
                when {
                    word == "-C" && value != null -> directories += value
                    word.startsWith("-C") && word.length > 2 -> directories += word.drop(2)
                    word in GLOBAL_VALUED -> globals += listOfNotNull(word, value).joinToString(" ")
                    else -> globals += word
                }
                index += if (word in GLOBAL_VALUED || word == "-C") 2 else 1
            }
            return GitCommand(directories, globals, words.getOrNull(index), words.drop(index + 1))
        }

        private val GLOBAL_VALUED =
            setOf("-c", "--git-dir", "--work-tree", "--namespace", "--config-env", "--super-prefix", "--attr-source")
        private val PUSH_VALUED = setOf("-o", "--push-option")
    }
}

package de.seuhd.codeslop.cli.hook

/**
 * A git command split as git(1) reads it: the [directories] of `-C`, the other global options before the subcommand
 * ([globals]), the [subcommand], and its [arguments]. A program `git-<subcommand>`, such as `git-push` in
 * `git --exec-path`, counts as `git <subcommand>`. The shell guard uses it (ADR 016).
 */
data class GitCommand(
    val directories: List<String>,
    val globals: List<String>,
    val subcommand: String?,
    val arguments: List<String>
) {
    /** The options of a push before `--`, each with its value. */
    val options: List<String>
        get() = split().first

    /** The remote of a push, from `--repo` or the first positional word, or null for the default remote. */
    val remote: String?
        get() =
            split().second.firstOrNull()
                ?: options.lastOrNull { it.startsWith("--repo") }?.substringAfter(' ')?.substringAfter('=')

    /** The refspecs of a push after its remote. */
    val refspecs: List<String>
        get() = split().second.drop(1)

    /** The push options that git push(1) does not document, which the guard cannot interpret. */
    val unknownOptions: List<String>
        get() = options.map { it.substringBefore(' ') }.filterNot(::known)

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
                valued(word) -> options += listOfNotNull(word, arguments.getOrNull(++index)).joinToString(" ")
                else -> options += word
            }
            index++
        }
        return options to positional
    }

    companion object {
        /** Parses [words] as a git command, or returns null when they do not run git. */
        fun of(words: List<String>): GitCommand? {
            val name = words.firstOrNull()?.substringAfterLast('/')
            return when {
                name == "git" -> withGlobals(words)

                name != null &&
                    PROGRAM.matches(
                        name
                    )
                -> GitCommand(emptyList(), emptyList(), name.removePrefix(PROGRAM_PREFIX), words.drop(1))

                else -> null
            }
        }

        private fun withGlobals(words: List<String>): GitCommand {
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

        // External: https://git-scm.com/docs/git-push the options of git push, which parse-options also accepts as a
        // unique prefix, such as --no-veri for --no-verify
        private fun known(option: String): Boolean {
            val name = option.substringBefore('=')
            return if (name.startsWith("--")) {
                name.length > 2 && LONG.any { it.startsWith(name) }
            } else {
                name.length > 1 && name.drop(1).all { it in SHORT }
            }
        }

        private fun valued(word: String): Boolean =
            '=' !in word && (word in SHORT_VALUED || (word.startsWith("--") && LONG_VALUED.any { it.startsWith(word) }))

        private const val PROGRAM_PREFIX = "git-"
        private val PROGRAM = Regex("""git-[a-z][a-z-]*""")
        private val GLOBAL_VALUED =
            setOf("-c", "--git-dir", "--work-tree", "--namespace", "--config-env", "--super-prefix", "--attr-source")
        private val SHORT_VALUED = setOf("-o")
        private val LONG_VALUED = setOf("--push-option", "--repo", "--receive-pack", "--exec", "--recurse-submodules")
        private const val SHORT = "vqdnfuo46"
        private val LONG =
            listOf(
                "--verbose",
                "--quiet",
                "--repo",
                "--all",
                "--branches",
                "--mirror",
                "--delete",
                "--tags",
                "--dry-run",
                "--porcelain",
                "--force",
                "--force-with-lease",
                "--force-if-includes",
                "--recurse-submodules",
                "--thin",
                "--receive-pack",
                "--exec",
                "--set-upstream",
                "--progress",
                "--prune",
                "--verify",
                "--follow-tags",
                "--signed",
                "--atomic",
                "--push-option",
                "--ipv4",
                "--ipv6"
            ).flatMap { listOf(it, "--no-" + it.removePrefix("--")) }
    }
}

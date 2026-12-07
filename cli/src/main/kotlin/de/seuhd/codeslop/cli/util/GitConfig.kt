package de.seuhd.codeslop.cli.util

import java.nio.file.Path

/**
 * The configuration of Git in a directory, read with one Git process, and the names of the remotes that it holds. A
 * key has the form of `git config`, such as `branch.main.remote`, in which only the name of the subsection keeps its
 * case. A value is the one of the configuration, without the rules that Git applies to the URL of a remote
 * ([GitRemotes]).
 */
class GitConfig(
    entries: List<Pair<String, String>>
) {
    private val values: Map<String, List<String>> = entries.groupBy({ it.first }, { it.second })

    /** The names of the remotes in their sorted order, as `git remote` lists them. */
    val remotes: List<String> =
        entries
            .map { it.first }
            .filter { it.startsWith(REMOTE) && it.count { c -> c == '.' } >= 2 }
            .map { it.removePrefix(REMOTE).substringBeforeLast('.') }
            .distinct()
            .sorted()

    /** The last value of [key], as `git config --get` gives it, or null without one. */
    fun get(key: String): String? = all(key).lastOrNull()

    /** Every value of [key] in the order of the configuration, as `git config --get-all` gives them. */
    fun all(key: String): List<String> = values[canonical(key)].orEmpty()

    companion object {
        private const val REMOTE = "remote."

        /** The configuration of Git in [dir], or an empty one when Git fails, such as for a missing directory. */
        fun read(dir: Path): GitConfig = parse(Git.run(dir, "config", "-z", "--list").orEmpty())

        /** The configuration of the output of `git config -z --list`. A key without a value has the empty value. */
        fun parse(text: String): GitConfig =
            GitConfig(
                text.split('\u0000').filter { it.isNotEmpty() }.map { entry ->
                    entry.substringBefore('\n') to entry.substringAfter('\n', "")
                }
            )

        /** The form of [key] that `git config --list` prints: the section and the name in lowercase. */
        fun canonical(key: String): String {
            val section = key.substringBefore('.').lowercase()
            val name = key.substringAfterLast('.').lowercase()
            val middle = key.substringAfter('.').substringBeforeLast('.', "")
            return if (key.count { it == '.' } < 2) "$section.$name" else "$section.$middle.$name"
        }
    }
}

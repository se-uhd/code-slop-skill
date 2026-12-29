package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.lang.CommentLanguages
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Glob

/**
 * The build files that the `[diff]` tables of the [profiles] name, and the thresholds in them (ADR 034). In the file of
 * a tool, these are the numbers at the key paths of the profiles. In any other build file, a number is a threshold when
 * its key path holds a word such as `coverage` ([KeyPaths]). A number in a comment sets nothing, so it is no threshold.
 */
class BuildFiles(
    profiles: List<Profile>
) {
    private val scripts = profiles.flatMap { it.diff.buildFiles }.distinct().map(::Glob)
    private val tools = profiles.flatMap { it.diff.thresholds }.map { it.files.map(::Glob) to it.keys }

    /** Whether the file at [path] is a build file. */
    operator fun contains(path: String): Boolean = scripts.any { it.matches(path) } || keys(path).isNotEmpty()

    /** The values of each threshold in the [text] of the build file at [path], in text order by key path. */
    fun thresholds(
        path: String,
        text: String
    ): Map<String, List<Double>> {
        val keys = keys(path)
        return KeyPaths
            .numbers(withoutComments(path, text))
            .filter { [key, _] -> if (keys.isEmpty()) named(key) else keys.any { it.matches(key) } }
            .groupBy({ it.first }, { it.second })
    }

    private fun keys(path: String): List<Regex> =
        tools.filter { [files, _] -> files.any { it.matches(path) } }.flatMap { it.second }

    private fun named(key: String): Boolean = THRESHOLD.containsMatchIn(key) && !OTHER_NUMBER.containsMatchIn(key)

    private fun withoutComments(
        path: String,
        text: String
    ): String {
        val language = Languages.of(path, Languages.all + CommentLanguages.buildFiles) { text } ?: return text
        val code = StringBuilder(text)
        for (comment in SourceFile(path, language, text).comments) {
            comment.range.filter { code[it] != '\n' }.forEach { code[it] = ' ' }
        }
        return code.toString()
    }

    private companion object {
        private val THRESHOLD = Regex("(?i)threshold|minimum|coverage")

        // ADR-034 the version of a coverage tool, its number of processes, and the time of a slow test set no minimum
        private val OTHER_NUMBER =
            Regex("(?i)\\b(?:dependencies|versions?)\\.|(?:version|concurrency|slowTestThreshold)$")
    }
}
